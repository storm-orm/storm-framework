/*
 * Copyright 2024 - 2026 the original author or authors.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package st.orm.core.template.impl;

import static java.util.Objects.requireNonNull;
import static java.util.stream.IntStream.range;
import static st.orm.Operator.IN;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import st.orm.Data;
import st.orm.Metamodel;
import st.orm.PersistenceException;
import st.orm.Ref;
import st.orm.SqlTemplateException;
import st.orm.core.spi.RowIdentity;
import st.orm.core.template.QueryTemplate;
import st.orm.core.template.impl.KeyedQuery.Row;
import st.orm.core.template.impl.KeyedQuery.Rows;
import st.orm.core.template.impl.ProjectionLists.ProjectionList;

/**
 * Completes the records of a projection with their lists.
 *
 * <p>The elements that were joined to a record are there already. The other lists are read here, each for the keys of
 * all records at once, one statement per chunk of keys. That statement joins the lists of its elements as any query
 * does, so the number of statements follows from the shape of the projection and not from the number of rows. The
 * records are constructed from the innermost lists outwards.</p>
 *
 * @since 1.18
 */
final class ProjectionListReader {

    private final QueryTemplate template;

    ProjectionListReader(QueryTemplate template) {
        this.template = template;
    }

    /**
     * Completes the lists of the records of a query and constructs them.
     *
     * @param type the type of the records.
     * @param rows the rows of the query.
     * @return the rows with the constructed records.
     * @throws SqlTemplateException if a record could not be created.
     */
    <T> Rows<T> complete(Class<T> type, Rows<PendingRecord<T>> rows) throws SqlTemplateException {
        var records = complete(type, rows.content().stream().map(Row::value).toList());
        return new Rows<>(range(0, records.size())
                .mapToObj(i -> new Row<>(records.get(i), rows.content().get(i).cursor())).toList(), rows.more());
    }

    /**
     * Completes the lists of the given records and constructs them.
     *
     * @param type the type of the records.
     * @param records the records to complete, in the order of the result.
     * @return the records, in the same order.
     * @throws SqlTemplateException if a record could not be created.
     */
    private <T> List<T> complete(Class<T> type, List<PendingRecord<T>> records) throws SqlTemplateException {
        if (!records.isEmpty()) {
            for (var list : ProjectionLists.of(type)) {
                if (list.joined() && records.getFirst().elements() != null) {
                    constructElements(list, list.elementType(), records);
                } else {
                    readElements(list, list.elementType(), records);
                }
            }
        }
        var completed = new ArrayList<T>(records.size());
        for (var record : records) {
            completed.add(record.construct());
        }
        return completed;
    }

    /** Constructs the elements that were joined to the records and sets them on the records. */
    @SuppressWarnings("unchecked")
    private <T, E extends Data> void constructElements(ProjectionList list, Class<E> elementType,
                                                       List<PendingRecord<T>> records) throws SqlTemplateException {
        var pending = new ArrayList<PendingRecord<E>>();
        for (var record : records) {
            pending.addAll((List<PendingRecord<E>>) (List<?>) requireNonNull(record.elements()));
        }
        var elements = complete(elementType, pending);
        int from = 0;
        for (var record : records) {
            int to = from + requireNonNull(record.elements()).size();
            record.arguments()[list.component()] = List.copyOf(elements.subList(from, to));
            from = to;
        }
    }

    /** Reads the elements of a list for the keys of the records and sets them on the records. */
    private <T, E extends Data> void readElements(ProjectionList list, Class<E> elementType,
                                                  List<PendingRecord<T>> records) throws SqlTemplateException {
        // Records of the same row share their key, and so the list that is read for it.
        var elementsByKey = new LinkedHashMap<Object, List<E>>();
        for (var record : records) {
            elementsByKey.putIfAbsent(key(list, record), new ArrayList<>());
        }
        var rows = new ArrayList<Row<PendingRecord<E>>>();
        var keys = List.copyOf(elementsByKey.keySet());
        int chunkSize = KeyChunks.size(template.dialect(), list.compoundKey());
        for (int from = 0; from < keys.size(); from += chunkSize) {
            rows.addAll(read(list, elementType, keys.subList(from, Math.min(from + chunkSize, keys.size()))));
        }
        var elements = complete(elementType, rows.stream().map(Row::value).toList());
        for (int i = 0; i < rows.size(); i++) {
            Object key = RowIdentity.normalize(rows.get(i).cursor()[0]);
            var siblings = elementsByKey.get(key);
            if (siblings == null) {
                // The database matched the foreign key to a primary key that is not equal to it, as a collation that
                // ignores case does. Leaving the row out would return an incomplete list.
                throw new PersistenceException("Cannot assign a row of %s to its %s: the foreign key %s holds '%s', which the database matched to a primary key that is written differently. Write the two alike, or mark the list as @Joined, which leaves the match to the database."
                        .formatted(elementType.getSimpleName(), list, list.foreignKey(), key));
            }
            siblings.add(elements.get(i));
        }
        var lists = new LinkedHashMap<Object, List<E>>();
        elementsByKey.forEach((key, siblings) -> lists.put(key, List.copyOf(siblings)));
        for (var record : records) {
            record.arguments()[list.component()] = lists.get(key(list, record));
        }
    }

    /** Reads the elements of a list for the given keys, each with the key it belongs to. */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private <E extends Data> List<Row<PendingRecord<E>>> read(ProjectionList list, Class<E> elementType,
                                                              List<Object> keys) {
        // The foreign key and the primary key are named by the source entity, so the projection can leave them out.
        var foreignKey = (Metamodel) list.foreignKey();
        List<Ref<Data>> parents = keys.stream()
                .map(key -> (Ref<Data>) template.ref((Class<Data>) foreignKey.fieldType(), key))
                .toList();
        var builder = (SelectBuilderImpl) SelectBuilderImpl.selectElements(template, elementType)
                .whereRef(foreignKey, IN, parents)
                .orderBy((Metamodel) list.elementKey());
        return builder.getPendingRows(List.of(foreignKey));
    }

    private static Object key(ProjectionList list, PendingRecord<?> record) {
        return RowIdentity.normalize(record.arguments()[list.keyComponent()]);
    }
}
