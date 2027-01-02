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
package st.orm.tck;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static st.orm.Operator.EQUALS;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import javax.sql.DataSource;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import st.orm.Metamodel;
import st.orm.Pageable;
import st.orm.Ref;
import st.orm.Scrollable;
import st.orm.Window;
import st.orm.core.template.ORMTemplate;
import st.orm.core.template.QueryBuilder;
import st.orm.core.template.SqlInterceptor;
import st.orm.core.template.TemplateString;
import st.orm.tck.model.Owner;
import st.orm.tck.model.Pet;
import st.orm.tck.model.PetType;
import st.orm.tck.model.Vet;
import st.orm.tck.model.VetSpecialty;
import st.orm.tck.model.VetSpecialtyPK;

/**
 * Read-in-parts conformance: every dialect renders the keyset predicate, the ordering and the window limit, every
 * window comes back in the request's sort order with its tokens read from the row, and the offset reads, page and
 * slice, render their offset, limit and count.
 *
 * <p>The suite relies on the shared seed data: six vets with ids 1 to 6, ten owners of whom two share the last name
 * Davis, and thirteen pets over six types. Names are capitalised words, so binary and case-insensitive collations
 * agree on their order.</p>
 */
@SuppressWarnings("ALL")
public abstract class AbstractPaginationConformanceTest {

    protected DataSource dataSource;

    @BeforeEach
    final void bindDataSource(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    private static final Metamodel.Key<Vet, Object> VET_ID = Metamodel.key(Metamodel.of(Vet.class, "id"));
    private static final Metamodel.Key<Owner, Object> OWNER_ID = Metamodel.key(Metamodel.of(Owner.class, "id"));
    private static final Metamodel<Owner, Object> OWNER_LAST_NAME = Metamodel.of(Owner.class, "lastName");
    private static final Metamodel<Owner, Object> OWNER_FIRST_NAME = Metamodel.of(Owner.class, "firstName");
    private static final Metamodel.Key<Pet, Object> PET_ID = Metamodel.key(Metamodel.of(Pet.class, "id"));
    private static final Metamodel<Pet, Object> PET_TYPE = Metamodel.of(Pet.class, "type");
    private static final Metamodel<Pet, Object> PET_NAME = Metamodel.of(Pet.class, "name");
    private static final Metamodel<Pet, Object> PET_TYPE_NAME = Metamodel.of(Pet.class, "type.name");
    private static final Metamodel.Key<VetSpecialty, Object> VET_SPECIALTY_ID =
            Metamodel.key(Metamodel.of(VetSpecialty.class, "id"));

    private static final Comparator<Owner> BY_LAST_THEN_FIRST_THEN_ID = Comparator.comparing(Owner::lastName)
            .thenComparing(Owner::firstName)
            .thenComparing(Owner::id);

    private static List<Integer> ids(List<Window<Vet>> windows) {
        return windows.stream().flatMap(window -> window.content().stream()).map(Vet::id).toList();
    }

    @Test
    public void windowsByKeyCoverEveryRowInKeyOrder() {
        var windows = ORMTemplate.of(dataSource).entity(Vet.class).windows(Scrollable.of(VET_ID, 4)).toList();
        assertEquals(2, windows.size());
        assertEquals(List.of(1, 2, 3, 4, 5, 6), ids(windows));
        assertTrue(windows.get(0).hasNext());
        assertFalse(windows.get(1).hasNext());
    }

    @Test
    public void descendingKeyReversesTheSequence() {
        var windows = ORMTemplate.of(dataSource).entity(Vet.class)
                .windows(Scrollable.of(VET_ID, 4).descending())
                .toList();
        assertEquals(List.of(6, 5, 4, 3, 2, 1), ids(windows));
    }

    @Test
    public void sortFieldsOrderBeforeTheKeyEachInItsOwnDirection() {
        var orm = ORMTemplate.of(dataSource);
        var expected = orm.entity(Owner.class).select().getResultList().stream()
                .sorted(Comparator.comparing(Owner::lastName)
                        .thenComparing(Owner::firstName, Comparator.reverseOrder())
                        .thenComparing(Owner::id))
                .map(Owner::id)
                .toList();
        var window = orm.entity(Owner.class)
                .scroll(Scrollable.of(OWNER_ID, 10).sortBy(OWNER_LAST_NAME).sortByDescending(OWNER_FIRST_NAME));
        assertEquals(expected, window.content().stream().map(Owner::id).toList());
        assertFalse(window.hasNext());
        assertFalse(window.hasPrevious());
    }

    @Test
    public void windowsWithSortFieldsContinueWhereTheLastOneEnded() {
        var orm = ORMTemplate.of(dataSource);
        var expected = orm.entity(Owner.class).select().getResultList().stream()
                .sorted(BY_LAST_THEN_FIRST_THEN_ID).map(Owner::id).toList();
        var seen = new ArrayList<Integer>();
        var window = orm.entity(Owner.class)
                .scroll(Scrollable.of(OWNER_ID, 3).sortBy(OWNER_LAST_NAME).sortBy(OWNER_FIRST_NAME));
        while (true) {
            window.content().forEach(owner -> seen.add(owner.id()));
            if (!window.hasNext()) {
                break;
            }
            window = orm.entity(Owner.class).scroll(window.next());
        }
        assertEquals(expected, seen);
    }

    @Test
    public void previousWindowComesBackInSortOrderWithItsFlags() {
        var orm = ORMTemplate.of(dataSource);
        var request = Scrollable.of(OWNER_ID, 4).sortBy(OWNER_LAST_NAME).sortBy(OWNER_FIRST_NAME);
        var first = orm.entity(Owner.class).scroll(request);
        assertFalse(first.hasPrevious());
        assertTrue(first.hasNext());
        var second = orm.entity(Owner.class).scroll(first.next());
        assertTrue(second.hasPrevious());
        assertTrue(second.hasNext());
        var back = orm.entity(Owner.class).scroll(second.previous());
        assertEquals(first.content(), back.content());
        assertTrue(back.hasNext());
        assertFalse(back.hasPrevious());
        var forwardAgain = orm.entity(Owner.class).scroll(back.next());
        assertEquals(second.content(), forwardAgain.content());
    }

    @Test
    public void beforeTheFirstRowIsEmptyAndTheAnchorFollows() {
        var window = ORMTemplate.of(dataSource).entity(Vet.class).scroll(Scrollable.of(VET_ID, 3).before(1));
        assertTrue(window.isEmpty());
        assertTrue(window.hasNext());
        assertFalse(window.hasPrevious());
        assertNull(window.<Vet>next());
    }

    @Test
    public void refsCarryTokensReadFromTheRow() {
        var owners = ORMTemplate.of(dataSource).entity(Owner.class);
        var first = owners.selectRef().scroll(Scrollable.of(OWNER_ID, 4).sortBy(OWNER_LAST_NAME));
        assertEquals(4, first.size());
        assertNotNull(first.<Owner>next());
        var second = owners.scrollRef(first.next());
        var expected = owners.select().getResultList().stream()
                .sorted(Comparator.comparing(Owner::lastName).thenComparing(Owner::id))
                .map(Owner::id)
                .toList();
        var seen = new ArrayList<Object>(first.content().stream().map(Ref::id).toList());
        seen.addAll(second.content().stream().map(Ref::id).toList());
        assertEquals(expected.subList(0, 8), seen);
        assertEquals(first.content(), owners.scrollRef(second.previous()).content());
    }

    @Test
    public void referenceSortFieldSortsByTheReferencedKey() {
        var orm = ORMTemplate.of(dataSource);
        // The reference's column carries the referenced key, so a pet sorts by its type id. Read as refs, so the
        // comparison stays on ids and no dialect has to parse the pet's date column.
        var rows = orm.query(TemplateString.of("SELECT id, type_id FROM pet")).getResultList();
        var expected = rows.stream()
                .map(row -> new int[] {((Number) row[0]).intValue(), ((Number) row[1]).intValue()})
                .sorted(Comparator.<int[]>comparingInt(row -> row[1]).thenComparingInt(row -> row[0]))
                .map(row -> row[0])
                .toList();
        var window = orm.entity(Pet.class).selectRef().scroll(Scrollable.of(PET_ID, 20).sortBy(PET_TYPE));
        assertEquals(expected, window.content().stream().map(ref -> ((Number) ref.id()).intValue()).toList());
        assertNotNull(window.<Pet>next());
    }

    @Test
    public void cursorStringContinuesAtTheSamePosition() {
        var owners = ORMTemplate.of(dataSource).entity(Owner.class);
        var request = Scrollable.of(OWNER_ID, 4).sortBy(OWNER_LAST_NAME);
        var first = owners.scroll(request);
        var fromToken = owners.scroll(first.next());
        var fromCursor = owners.scroll(request.from(first.nextCursor()));
        assertEquals(fromToken.content(), fromCursor.content());
        assertEquals(first.content(), owners.scroll(request.from(fromCursor.previousCursor())).content());
    }

    @Test
    public void sliceFollowsTheRequestOrderingAndThePageNumber() {
        var orm = ORMTemplate.of(dataSource);
        var vets = orm.entity(Vet.class);
        var pageable = Pageable.ofSize(4).sortBy(Metamodel.of(Vet.class, "id"));
        var first = vets.slice(pageable);
        assertEquals(List.of(1, 2, 3, 4), first.stream().map(Vet::id).toList());
        assertTrue(first.hasNext());
        assertFalse(first.hasPrevious());
        var rest = vets.slice(pageable.next());
        assertEquals(List.of(5, 6), rest.stream().map(Vet::id).toList());
        assertFalse(rest.hasNext());
        assertTrue(rest.hasPrevious());
        // The query's own ordering serves a request without sort orders.
        var ordered = vets.select().orderBy(Metamodel.of(Vet.class, "id")).slice(1, 4);
        assertEquals(rest.content(), ordered.content());
        var refs = vets.sliceRef(Pageable.ofSize(4).sortBy(Metamodel.of(Vet.class, "id")));
        assertEquals(List.of(1, 2, 3, 4), refs.stream().map(ref -> ref.id()).toList());
        assertTrue(refs.hasNext());
    }

    @Test
    public void pageCountsAFullPageAndDerivesTheTotalFromAShortOne() {
        var vets = ORMTemplate.of(dataSource).entity(Vet.class);
        var pageable = Pageable.ofSize(4).sortByDescending(Metamodel.of(Vet.class, "id"));
        var first = vets.page(pageable);
        assertEquals(List.of(6, 5, 4, 3), first.stream().map(Vet::id).toList());
        assertEquals(6, first.totalCount());
        assertEquals(2, first.totalPages());
        assertTrue(first.hasNext());
        assertFalse(first.hasPrevious());
        assertNull(first.previous());
        var last = vets.page(first.next());
        assertEquals(List.of(2, 1), last.stream().map(Vet::id).toList());
        assertEquals(6, last.totalCount());
        assertFalse(last.hasNext());
        assertTrue(last.hasPrevious());
        assertEquals(first.content(), vets.page(last.previous()).content());
        // A page beyond the end is empty and still reports the total.
        var beyond = vets.page(Pageable.of(5, 4).sortByDescending(Metamodel.of(Vet.class, "id")));
        assertTrue(beyond.isEmpty());
        assertEquals(6, beyond.totalCount());
        assertTrue(beyond.hasPrevious());
    }

    @Test
    public void pageRefReadsRefsWithTheSameTotal() {
        var vets = ORMTemplate.of(dataSource).entity(Vet.class);
        var id = Metamodel.of(Vet.class, "id");
        var refs = vets.pageRef(Pageable.ofSize(4).sortBy(id));
        assertEquals(List.of(1, 2, 3, 4), refs.stream().map(ref -> ref.id()).toList());
        assertEquals(6, refs.totalCount());
        assertTrue(refs.hasNext());
        // The query builder pages with its own ordering, and a total the application holds skips the count query.
        var counted = vets.select().orderBy(id).page(Pageable.of(1, 4), 6);
        assertEquals(List.of(5, 6), counted.stream().map(Vet::id).toList());
        assertEquals(6, counted.totalCount());
        assertFalse(counted.hasNext());
    }

    @Test
    public void compoundKeyIsReadFromTheRowForEntitiesAndRefs() {
        // The inline key expands into its columns for the keyset predicate and the ordering, and comes back from
        // the row as the record, for the entity and for a ref that carries the key as its id.
        var orm = ORMTemplate.of(dataSource);
        var expected = orm.entity(VetSpecialty.class).select().getResultList().stream()
                .map(VetSpecialty::id)
                .sorted(Comparator.comparing(VetSpecialtyPK::vetId).thenComparing(VetSpecialtyPK::specialtyId))
                .toList();
        var first = orm.entity(VetSpecialty.class).scroll(Scrollable.of(VET_SPECIALTY_ID, 2));
        assertEquals(expected.subList(0, 2), first.content().stream().map(VetSpecialty::id).toList());
        var second = orm.entity(VetSpecialty.class).scroll(first.next());
        assertEquals(expected.subList(2, 4), second.content().stream().map(VetSpecialty::id).toList());
        assertEquals(first.content(), orm.entity(VetSpecialty.class).scroll(second.previous()).content());
        var refs = orm.entity(VetSpecialty.class).selectRef().scroll(first.next());
        assertEquals(expected.subList(2, 4), refs.content().stream().map(Ref::id).toList());
        var last = orm.entity(VetSpecialty.class).scroll(Scrollable.of(VET_SPECIALTY_ID, 2).descending());
        assertEquals(expected.reversed().subList(0, 2), last.content().stream().map(VetSpecialty::id).toList());
    }

    @Test
    public void cursorColumnsTheSelectListCarriesAreNotSelectedAgain() {
        // A window reads its sort and key values from the row without widening the select list for a column it
        // already carries: an entity scrolled by its key runs the plain select, and a ref scrolled by a sort field
        // appends that field once.
        var orm = ORMTemplate.of(dataSource);
        var plain = selectList(captureSql(() -> orm.entity(Vet.class).select().limit(5).getResultList()));
        var scrolled = selectList(captureSql(() -> orm.entity(Vet.class).scroll(Scrollable.of(VET_ID, 4))));
        assertEquals(plain, scrolled);
        var refs = selectList(captureSql(() ->
                orm.entity(Owner.class).selectRef().scroll(Scrollable.of(OWNER_ID, 4).sortBy(OWNER_LAST_NAME))));
        assertEquals(2, refs.size(), refs.toString());
    }

    private static String captureSql(Runnable action) {
        var statements = new ArrayList<String>();
        SqlInterceptor.intercept(sql -> {
            statements.add(sql.statement());
            return sql;
        }, action);
        assertEquals(1, statements.size(), statements.toString());
        return statements.getFirst();
    }

    /** The select list of a statement as rendered, one entry per column. */
    private static List<String> selectList(String sql) {
        int from = sql.indexOf("\nFROM ");
        String select = sql.substring(sql.indexOf("SELECT ") + 7, from);
        return List.of(select.split(", "));
    }

    @Test
    public void offsetReadsNeedNoOrderingOfTheirOwn() {
        // An unordered offset read is the documented first page; its order is the database's choice, its shape is
        // not, and every dialect renders it, with a constant ordering where the grammar demands one.
        var vets = ORMTemplate.of(dataSource).entity(Vet.class);
        var page = vets.page(0, 4);
        assertEquals(4, page.size());
        assertEquals(6, page.totalCount());
        assertTrue(page.hasNext());
        var slice = vets.slice(0, 4);
        assertEquals(4, slice.size());
        assertTrue(slice.hasNext());
        var rest = vets.sliceRef(1, 4);
        assertEquals(2, rest.size());
        assertFalse(rest.hasNext());
        assertEquals(2, vets.select().offset(2).limit(2).getResultList().size());
        assertEquals(4, vets.select().offset(2).getResultList().size());
    }

    @Test
    public void existsStopsAtTheFirstRowInEveryShape() {
        // The existence test rides the dialect's first-row clause, after SELECT or at the end, and its derived table
        // carries the dialect's ordering for an offset.
        var orm = ORMTemplate.of(dataSource);
        var vets = orm.entity(Vet.class);
        List<String> statements = new ArrayList<>();
        SqlInterceptor.observe(sql -> statements.add(sql.statement()), () -> {
            assertTrue(vets.select().exists());
            assertTrue(vets.select().where(VET_ID, EQUALS, 1).exists());
            assertFalse(vets.select().where(VET_ID, EQUALS, -1).exists());
        });
        assertTrue(statements.stream().noneMatch(sql -> sql.contains("COUNT")), statements::toString);
        assertTrue(vets.select().orderBy(VET_ID).distinct().exists());
        assertTrue(vets.select().offset(5).exists());
        assertFalse(vets.select().offset(6).exists());
        assertTrue(vets.select().offset(4).limit(3).exists());
        assertFalse(vets.select().limit(0).exists());
        var pets = orm.entity(Pet.class);
        assertTrue(pets.select().groupBy(PET_TYPE).having(TemplateString.of("COUNT(*) > 0")).exists());
        assertFalse(pets.select().groupBy(PET_TYPE).having(TemplateString.of("COUNT(*) > 1000")).exists());
        assertTrue(vets.existsById(1));
        assertFalse(vets.existsById(-1));
        assertTrue(vets.exists());
    }

    record Names(@Nullable String first, @Nullable String second) {}

    record TypeCount(@Nullable String type, long count) {}

    record PetAndType(Pet pet, PetType type) {}

    record TypeRecordCount(PetType type, long count) {}

    @Test
    public void rowsOfATemplateAreCountedWhenItsColumnsShareAName() {
        // Some databases refuse two columns of one name in a derived table, or a column without any.
        var orm = ORMTemplate.of(dataSource);
        var pets = orm.entity(Pet.class);
        var names = pets.select(Names.class, TemplateString.raw("\0, \0", PET_NAME, PET_TYPE_NAME));
        assertCounted(names);
        assertCounted(names.distinct());
        assertCounted(names.limit(3));
        assertCounted(names.orderBy(PET_NAME).offset(2));
        assertCounted(names.distinct().orderBy(PET_NAME).offset(2));
        assertCounted(names.distinct().offset(2).limit(3));
        assertCounted(names.offset(1000));
        assertCounted(pets.select(Names.class, TemplateString.raw("DISTINCT \0, UPPER(\0)", PET_NAME, PET_NAME)));
        assertCounted(pets.select(Names.class, TemplateString.raw("DISTINCT \0, \0", PET_NAME, PET_NAME)));
        assertCounted(pets.select(Names.class, TemplateString.raw("MIN(\0), MAX(\0)", PET_NAME, PET_NAME)));
        assertCounted(pets.select(Long.class, TemplateString.of("COUNT(*)")));
        assertCounted(pets.select(PetAndType.class, TemplateString.raw("\0, \0", Pet.class, PetType.class)));
        assertCounted(pets.select().distinct().orderBy(PET_NAME).offset(2));
        assertCounted(pets.select().distinct().offset(2));
        assertCounted(pets.select().distinct().offset(1000));
    }

    @Test
    public void groupsOfATemplateAreCounted() {
        var pets = ORMTemplate.of(dataSource).entity(Pet.class);
        var types = pets.select(TypeCount.class, TemplateString.raw("\0, COUNT(*)", PET_TYPE_NAME)).groupBy(PET_TYPE_NAME);
        assertCounted(types);
        assertCounted(types.having(TemplateString.of("COUNT(*) > 1")));
        assertCounted(types.having(TemplateString.of("COUNT(*) > 1000")));
        assertCounted(types.limit(2));
        var records = pets.select(TypeRecordCount.class, TemplateString.raw("\0, COUNT(*)", PetType.class)).groupBy(PET_TYPE);
        assertCounted(records);
        assertEquals(records.getResultList().size(), records.page(0, 2).totalCount());
    }

    /** Asserts that a query counts the rows it returns, and that it exists if it returns any. */
    private static void assertCounted(QueryBuilder<?, ?, ?> query) {
        int expected = query.getResultList().size();
        assertEquals(expected, query.getResultCount());
        assertEquals(expected > 0, query.exists());
    }
}
