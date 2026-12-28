package st.orm.core;

import static java.util.Comparator.comparing;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static st.orm.StormConfig.UPDATE_DEFAULT_MODE;
import static st.orm.StormConfig.UPDATE_MAX_SHAPES;
import static st.orm.UpdateMode.ENTITY;
import static st.orm.core.template.SqlInterceptor.observe;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.IntStream;
import javax.sql.DataSource;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.JdbcTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import st.orm.DbTable;
import st.orm.DynamicUpdate;
import st.orm.Entity;
import st.orm.EntityCallback;
import st.orm.PK;
import st.orm.StormConfig;
import st.orm.core.repository.EntityRepository;
import st.orm.core.template.ORMTemplate;

/**
 * An update writes the columns that changed since the transaction read the row. In one call, the most common
 * combinations of changed columns have a statement of their own, and the other rows are written in full.
 */
@SuppressWarnings("ALL")
@ExtendWith(SpringExtension.class)
@ContextConfiguration(classes = IntegrationConfig.class)
@JdbcTest
public class FieldUpdateIntegrationTest {

    private static final String FULL =
            "UPDATE owner_nullable_address SET first_name = ?, last_name = ?, address = ?, telephone = ? WHERE id = ?";

    @Autowired
    private DataSource dataSource;

    @DbTable("owner_nullable_address")
    public record Contact(
            @PK Integer id,
            String firstName,
            String lastName,
            @Nullable String address,
            @Nullable String telephone
    ) implements Entity<Integer> {

        /** Returns a copy with other values in the given columns: any of "f", "l", "a" and "t". */
        Contact change(String columns) {
            return new Contact(id,
                    columns.contains("f") ? firstName + "!" : firstName,
                    columns.contains("l") ? lastName + "!" : lastName,
                    columns.contains("a") ? address + "!" : address,
                    columns.contains("t") ? telephone + "!" : telephone);
        }
    }

    @DynamicUpdate(ENTITY)
    @DbTable("owner_nullable_address")
    public record FullContact(
            @PK Integer id,
            String firstName,
            String lastName,
            @Nullable String address,
            @Nullable String telephone
    ) implements Entity<Integer> {}

    /** The statement that writes the given columns. */
    private static String set(String columns) {
        var assignments = new ArrayList<String>();
        if (columns.contains("f")) assignments.add("first_name = ?");
        if (columns.contains("l")) assignments.add("last_name = ?");
        if (columns.contains("a")) assignments.add("address = ?");
        if (columns.contains("t")) assignments.add("telephone = ?");
        return "UPDATE owner_nullable_address SET %s WHERE id = ?".formatted(String.join(", ", assignments));
    }

    private static List<String> updates(Runnable action) {
        var statements = new ArrayList<String>();
        observe(sql -> {
            if (sql.statement().startsWith("UPDATE")) {
                statements.add(sql.statement().replaceAll("\\s+", " "));
            }
        }, action::run);
        return statements;
    }

    private EntityRepository<Contact, Integer> contacts() {
        return ORMTemplate.of(dataSource).entity(Contact.class);
    }

    /** Inserts the given number of rows and reads them, so the transaction knows their state. */
    private static List<Contact> read(EntityRepository<Contact, Integer> contacts, int count) {
        List<Integer> ids = contacts.insertAndFetchIds(IntStream.range(0, count)
                .mapToObj(i -> new Contact(null, "Betty" + i, "Davis" + i, "638 Cardinal Ave.", "608-555-1749"))
                .toList());
        return contacts.findAllById(ids).stream().sorted(comparing(Contact::id)).toList();
    }

    /** The rows with their changes: a digit in front of the columns repeats the combination. */
    private static List<Contact> change(List<Contact> rows, String... combinations) {
        var changed = new ArrayList<Contact>();
        for (String combination : combinations) {
            int count = Character.isDigit(combination.charAt(0)) ? combination.charAt(0) - '0' : 1;
            for (int i = 0; i < count; i++) {
                changed.add(rows.get(changed.size()).change(combination));
            }
        }
        return changed;
    }

    // One entity.

    @Test
    void anUpdateWritesTheChangedColumns() {
        var contacts = contacts();
        var contact = read(contacts, 1).getFirst();
        assertEquals(List.of(set("t")), updates(() -> contacts.update(contact.change("t"))));
        assertEquals(contact.change("t"), contacts.getById(contact.id()));
    }

    @Test
    void aRowThatWasNotReadIsWrittenInFull() {
        var contacts = contacts();
        var id = contacts.insertAndFetchId(new Contact(null, "Betty", "Davis", null, null));
        assertEquals(List.of(FULL), updates(() -> contacts.update(new Contact(id, "Betty", "Smith", null, null))));
    }

    @Test
    void anEntityCanKeepTheFullRow() {
        var contacts = ORMTemplate.of(dataSource).entity(FullContact.class);
        var contact = contacts.insertAndFetch(new FullContact(null, "Betty", "Davis", null, null));
        assertEquals(List.of(FULL), updates(() ->
                contacts.update(new FullContact(contact.id(), contact.firstName(), "Smith", null, null))));
    }

    @Test
    void theConfigurationCanKeepTheFullRow() {
        var contacts = ORMTemplate.of(dataSource, StormConfig.of(Map.of(UPDATE_DEFAULT_MODE, "ENTITY")))
                .entity(Contact.class);
        var contact = read(contacts, 1).getFirst();
        assertEquals(List.of(FULL), updates(() -> contacts.update(contact.change("t"))));
    }

    @Test
    void anUpdateOfOneEntityWritesTheChangedColumnsForEachCombination() {
        var contacts = contacts();
        var combinations = List.of("f", "l", "a", "t", "fl", "fa", "ft", "la", "lt", "at", "fla", "flt", "fat", "lat");
        for (int round = 0; round < 2; round++) {
            var rows = read(contacts, combinations.size());
            for (int i = 0; i < rows.size(); i++) {
                var changed = rows.get(i).change(combinations.get(i));
                assertEquals(List.of(set(combinations.get(i))), updates(() -> contacts.update(changed)));
                assertEquals(changed, contacts.getById(changed.id()));
            }
        }
    }

    // A batch.

    @Test
    void aBatchHasAStatementForEachCombination() {
        var contacts = contacts();
        var changed = change(read(contacts, 8), "2f", "l", "a", "3t", "fl");
        assertEquals(List.of(set("f"), set("l"), set("a"), set("t"), set("fl")), updates(() -> contacts.update(changed)));
        assertEquals(changed, contacts.findAllById(changed.stream().map(Contact::id).toList()).stream()
                .sorted(comparing(Contact::id)).toList());
    }

    @Test
    void theMostCommonCombinationsKeepTheirStatement() {
        var contacts = contacts();
        var changed = change(read(contacts, 18), "l", "4t", "3f", "fl", "2a", "ft", "3la", "2at", "fa");
        // Two or more rows change t, f, a, la and at. The other four combinations are written in full.
        assertEquals(List.of(set("t"), set("f"), set("a"), set("la"), set("at"), FULL),
                updates(() -> contacts.update(changed)));
        assertEquals(changed, contacts.findAllById(changed.stream().map(Contact::id).toList()).stream()
                .sorted(comparing(Contact::id)).toList());
    }

    @Test
    void theStatementsDoNotDependOnTheOrderOfTheRows() {
        var contacts = contacts();
        var combinations = new String[]{"4t", "f", "l", "a", "fl", "ft", "la"};
        var forward = change(read(contacts, 10), combinations);
        var backward = change(read(contacts, 10), combinations);
        Collections.reverse(backward);
        // Six combinations have one row each, so none of them comes before another: they are written in full.
        assertEquals(List.of(set("t"), FULL), updates(() -> contacts.update(forward)));
        assertEquals(List.of(set("t"), FULL), updates(() -> contacts.update(backward)));
    }

    @Test
    void anUnchangedRowIsNotWrittenAlongWithManyCombinations() {
        var contacts = contacts();
        var rows = read(contacts, 9);
        var changed = new ArrayList<>(change(rows, "f", "l", "a", "t", "fl", "ft", "la"));
        var unchanged = rows.get(7);
        // Another transaction can have changed the row by now: writing it would put the old values back.
        new JdbcTemplate(dataSource).update("UPDATE owner_nullable_address SET telephone = 'new' WHERE id = ?", unchanged.id());
        changed.add(unchanged);
        contacts.update(changed);
        assertEquals("new", contacts().getById(unchanged.id()).telephone());
    }

    @Test
    void rowsThatWereNotReadDoNotCountAsACombination() {
        var contacts = contacts();
        var changed = new ArrayList<>(change(read(contacts, 5), "f", "l", "a", "t", "fl"));
        var id = contacts.insertAndFetchId(new Contact(null, "Betty", "Davis", null, null));
        changed.addFirst(new Contact(id, "Betty", "Smith", null, null));
        assertEquals(List.of(FULL, set("f"), set("l"), set("a"), set("t"), set("fl")),
                updates(() -> contacts.update(changed)));
    }

    @Test
    void theNumberOfCombinationsCanBeConfigured() {
        var contacts = ORMTemplate.of(dataSource, StormConfig.of(Map.of(UPDATE_MAX_SHAPES, "1"))).entity(Contact.class);
        assertEquals(List.of(set("t")), updates(() -> contacts.update(change(read(contacts, 2), "2t"))));
        assertEquals(List.of(set("t"), FULL), updates(() -> contacts.update(change(read(contacts, 4), "2t", "f", "l"))));
        assertEquals(List.of(FULL), updates(() -> contacts.update(change(read(contacts, 2), "f", "l"))));
    }

    @Test
    void aStreamDecidesOnTheRowsItHasRead() {
        var contacts = ORMTemplate.of(dataSource, StormConfig.of(Map.of(UPDATE_MAX_SHAPES, "1"))).entity(Contact.class);
        var changed = change(read(contacts, 9), "3t", "3f", "2t", "f");
        // The first three rows change the telephone, which takes the one statement there is, also for later rows.
        assertEquals(List.of(set("t"), FULL), updates(() -> contacts.update(changed.stream(), 3)));
        assertEquals(changed, contacts.findAllById(changed.stream().map(Contact::id).toList()).stream()
                .sorted(comparing(Contact::id)).toList());
    }

    @Test
    void anUpsertReturnsTheIdOfAnUnchangedRow() {
        var contacts = ORMTemplate.of(dataSource).entity(Contact.class);
        var rows = read(contacts, 2);
        assertEquals(List.of(set("t")), updates(() -> {
            var ids = contacts.upsertAndFetchIds(List.of(rows.get(0).change(""), rows.get(1).change("t")));
            assertEquals(Set.of(rows.get(0).id(), rows.get(1).id()), Set.copyOf(ids));
        }));
    }

    // Callbacks.

    @Test
    void aColumnThatACallbackSetsIsWritten() {
        var contacts = ORMTemplate.of(dataSource).withEntityCallback(new EntityCallback<Contact>() {
            @Override
            public Contact beforeUpdate(Contact contact) {
                return new Contact(contact.id(), contact.firstName(), contact.lastName(), "set by the callback",
                        contact.telephone());
            }
        }).entity(Contact.class);
        var rows = read(contacts, 5);
        assertEquals(List.of(set("at")), updates(() -> contacts.update(rows.get(0).change("t"))));
        assertEquals(List.of(set("at")), updates(() -> contacts.update(List.of(rows.get(1).change("t")))));
        assertEquals(List.of(set("at")), updates(() -> contacts.upsert(rows.get(2).change("t"))));
        assertEquals(List.of(set("at")), updates(() -> contacts.upsert(List.of(rows.get(3).change("t")))));
        assertEquals(List.of(set("at")), updates(() -> contacts.upsertAndFetchIds(List.of(rows.get(4).change("t")))));
        rows.forEach(row -> assertEquals("set by the callback", contacts.getById(row.id()).address()));
    }
}
