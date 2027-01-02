package st.orm.spi.mssqlserver;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static st.orm.core.template.SqlInterceptor.observe;
import static st.orm.core.template.TemplateString.raw;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import javax.sql.DataSource;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.MSSQLServerContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import st.orm.Entity;
import st.orm.FK;
import st.orm.Metamodel;
import st.orm.PK;
import st.orm.Ref;
import st.orm.core.template.Column;
import st.orm.core.template.ORMTemplate;
import st.orm.core.template.QueryBuilder;
import st.orm.tck.ContainerDataSource;
import st.orm.test.StormTest;

/**
 * SQL Server does not resolve functional dependency from a grouped key, so an identity grouping has to name every
 * column of the select list rather than the key alone. The caller writes the same query as on any other database;
 * the dialect decides what it takes to express it here.
 *
 * <p>H2 and PostgreSQL accept the key alone, so nothing in the main suite exercises this expansion. These tests do,
 * against a real SQL Server.</p>
 *
 * @since 1.14
 */
@Testcontainers
@StormTest(scripts = "/data.sql")
public class MSSQLServerGroupByIdentityTest {

    @SuppressWarnings("resource")
    @Container
    public static MSSQLServerContainer<?> sqlServerContainer =
            new MSSQLServerContainer<>("mcr.microsoft.com/mssql/server:2019-latest")
                    .acceptLicense()
                    .withPassword("test@1234")
                    .waitingFor(Wait.forListeningPort());

    public static DataSource dataSource() {
        return ContainerDataSource.of(sqlServerContainer.getJdbcUrl(), sqlServerContainer.getUsername(),
                sqlServerContainer.getPassword());
    }

    private DataSource dataSource;

    @BeforeEach
    void bindDataSource(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    public record Owner(
            @PK Integer id,
            String firstName,
            String lastName,
            @Nullable String telephone
    ) implements Entity<Integer> {}

    public record Pet(
            @PK Integer id,
            String name,
            @Nullable LocalDate birthDate,
            @Nullable @FK Owner owner
    ) implements Entity<Integer> {}

    private record OwnerPetCount(Owner owner, long petCount) {}

    private static final Metamodel<Pet, Integer> OWNER_ID = Metamodel.of(Pet.class, "owner.id");

    /**
     * The grouping the caller wrote names one owner. SQL Server rejects the statement unless every selected column
     * of that owner is grouped, so reaching the assertions is the result.
     */
    @Test
    public void anIdentityGroupingExpandsToTheSelectedColumns() {
        var orm = ORMTemplate.of(dataSource);
        observe(sql -> {
            String statement = sql.statement();
            String groupBy = statement.substring(statement.toUpperCase().indexOf("GROUP BY"));
            assertTrue(groupBy.split(",").length >= 4,
                    "SQL Server needs every selected column of the owner grouped: " + statement);
            assertTrue(groupBy.contains("first_name"),
                    "The expansion must carry the owner's selected columns: " + statement);
        }, () -> {
            var counts = orm.selectFrom(Pet.class, OwnerPetCount.class, raw("\0, COUNT(*)", Owner.class))
                    .groupBy(OWNER_ID)
                    .getResultList();
            assertFalse(counts.isEmpty());
            assertTrue(counts.stream().allMatch(count -> count.petCount() > 0));
        });
    }

    /**
     * The expansion is the dialect's alone: it swaps the key for the selected columns and nothing else.
     */
    @Test
    public void theDialectReturnsTheSelectedColumnsForAnIdentityGrouping() {
        var dialect = new MSSQLServerSqlDialect();
        List<Column> key = List.of();
        List<Column> selected = List.of();
        assertEquals(selected, dialect.groupBy(key, selected));
    }

    private record OwnerRefCount(@Nullable Ref<Owner> owner, long petCount) {}

    private record NameCount(@Nullable String name, long petCount) {}

    private static final Metamodel<Pet, Owner> OWNER = Metamodel.of(Pet.class, "owner");

    /** Runs the query and returns the columns that its statement groups by. */
    private static String groupingOf(QueryBuilder<?, ?, ?> query) {
        var groupings = new ArrayList<String>();
        observe(sql -> groupings.add(sql.statement().replaceAll("(?s).*GROUP BY ([^\n]+).*", "$1")),
                () -> assertFalse(query.getResultList().isEmpty()));
        return groupings.getFirst();
    }

    /**
     * A foreign key is no key of the pet, whose other columns differ within a group.
     */
    @Test
    public void groupingByAForeignKeyNamesItsColumnAlone() {
        var orm = ORMTemplate.of(dataSource);
        var query = orm.selectFrom(Pet.class, OwnerRefCount.class, raw("\0, COUNT(*)", OWNER)).groupBy(OWNER);
        assertEquals("p.owner_id", groupingOf(query));
        var owners = orm.selectFrom(Pet.class).getResultList().stream().map(Pet::owner).distinct().count();
        assertEquals(owners, query.getResultList().size());
        assertEquals(owners, query.getResultCount());
    }

    /**
     * A query that selects a column of the owner names it next to the foreign key. Owners with the same last name stay
     * apart.
     */
    @Test
    public void groupingByAForeignKeyAndAColumnOfTheOwnerNamesBoth() {
        var lastName = Metamodel.<Pet, String>of(Pet.class, "owner.lastName");
        var orm = ORMTemplate.of(dataSource);
        var query = orm.selectFrom(Pet.class, NameCount.class, raw("\0, COUNT(*)", lastName)).groupBy(OWNER, lastName);
        assertEquals("p.owner_id, o.last_name", groupingOf(query));
        assertEquals(query.getResultList().size(), orm.selectFrom(Pet.class, OwnerRefCount.class, raw("\0, COUNT(*)", OWNER))
                .groupBy(OWNER).getResultList().size());
    }
}
