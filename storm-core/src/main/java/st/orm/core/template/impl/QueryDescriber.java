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

import java.sql.Connection;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import st.orm.PersistenceException;

/**
 * Describes the columns that queries return, as the database reports them.
 *
 * <p>The database checks a query in the place a read of its projection gives it, with the columns in the select list,
 * so it finds a column exactly where a read finds it. The condition holds for no row, so the statement returns none. A
 * database can still compute a part of the query that always has one row, such as an aggregate without
 * {@code GROUP BY}, while it plans the statement. A column is therefore described once, however many types read it.</p>
 */
final class QueryDescriber {

    private static final String FAILURE = "Failed to check the query of a projection.";

    /**
     * What the database reports for a query.
     *
     * @param refusal why the database does not accept the query, or {@code null} where it does.
     * @param columns the columns described so far, by the name a read gives them.
     */
    record QueryDescription(@Nullable String refusal, Map<String, ColumnDescription> columns) {}

    /**
     * What the database reports for a column of the result of a query.
     *
     * @param refusal  why the column cannot be selected, or {@code null} where it can.
     * @param dataType the SQL type from {@link java.sql.Types}.
     * @param typeName the database-specific type name; empty where the driver reports none.
     */
    record ColumnDescription(@Nullable String refusal, int dataType, String typeName) {}

    private final SchemaProbe probe;
    private final Map<String, QueryDescription> descriptions = new HashMap<>();

    QueryDescriber(Connection connection) {
        this.probe = new SchemaProbe(connection, FAILURE);
    }

    /**
     * Describes columns of the result of a query.
     *
     * @param query the query.
     * @param names the names of the columns, escaped as a read escapes them.
     * @return the description of the query, which holds every column that is named unless the query is refused.
     * @throws PersistenceException if the database cannot answer, such as for a lost connection.
     */
    QueryDescription describe(String query, List<String> names) {
        var description = descriptions.computeIfAbsent(query, ignore -> new QueryDescription(null, new HashMap<>()));
        var columns = description.columns();
        var missing = names.stream().filter(name -> !columns.containsKey(name)).distinct().toList();
        if (description.refusal() != null || missing.isEmpty()) {
            return description;
        }
        try (var ignore = probe.beginTransaction()) {
            return describe(query, missing, description);
        } catch (SQLException e) {
            throw new PersistenceException(FAILURE, e);
        }
    }

    private QueryDescription describe(String query, List<String> missing, QueryDescription description) {
        var columns = description.columns();
        String refusal;
        try {
            columns.putAll(select(query, missing));
            return description;
        } catch (SQLException e) {
            refusal = messageOf(e);
        }
        // The database names one problem, so the query is checked by itself, and each column after that.
        try {
            select(query, List.of());
            for (var name : missing) {
                columns.put(name, describe(query, name));
            }
            if (missing.stream().anyMatch(name -> columns.get(name).refusal() != null)) {
                return description;
            }
        } catch (SQLException e) {
            refusal = messageOf(e);
        }
        var refused = new QueryDescription(refusal, columns);
        descriptions.put(query, refused);
        return refused;
    }

    private ColumnDescription describe(String query, String name) {
        try {
            return select(query, List.of(name)).get(name);
        } catch (SQLException e) {
            return new ColumnDescription(messageOf(e), 0, "");
        }
    }

    /**
     * Selects columns from a query, without a row, and returns what the database reports for them.
     *
     * @throws SQLException if the database refuses the statement.
     * @throws PersistenceException if the database cannot answer.
     */
    private Map<String, ColumnDescription> select(String query, List<String> names) throws SQLException {
        String columns = names.isEmpty() ? "1" : names.stream().map("q."::concat).collect(Collectors.joining(", "));
        String sql = "SELECT %s FROM (%s) q WHERE 1 = 0".formatted(columns, query);
        return probe.select(sql, statement -> { }, resultSet -> {
            ResultSetMetaData metaData = resultSet.getMetaData();
            Map<String, ColumnDescription> descriptions = new LinkedHashMap<>();
            for (int index = 0; index < names.size(); index++) {
                String typeName = metaData.getColumnTypeName(index + 1);
                descriptions.put(names.get(index), new ColumnDescription(null, metaData.getColumnType(index + 1),
                        typeName == null ? "" : typeName));
            }
            return descriptions;
        });
    }

    /** Returns the message of the database on one line, as a list of findings needs it. */
    private static String messageOf(SQLException failure) {
        return String.valueOf(failure.getMessage()).strip().replaceAll("\\s+", " ");
    }
}
