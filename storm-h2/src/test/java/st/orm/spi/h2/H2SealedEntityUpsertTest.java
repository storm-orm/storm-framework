package st.orm.spi.h2;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.List;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import st.orm.DbTable;
import st.orm.Discriminator;
import st.orm.Entity;
import st.orm.PK;
import st.orm.TransactionOptions;
import st.orm.core.spi.TransactionRunner;
import st.orm.core.template.ORMTemplate;
import st.orm.core.template.SqlInterceptor;
import st.orm.test.StormTest;

/**
 * An upsert routes an entity that has a primary key to the update, which is dirty-checked. For a sealed entity the
 * state it was read with is kept under the sealed type, where the upsert finds it.
 */
@StormTest(scripts = "/data.sql")
public class H2SealedEntityUpsertTest {

    @Discriminator
    @DbTable("animal")
    public sealed interface Animal extends Entity<Integer> permits Cat, Dog {
    }

    public record Cat(@PK Integer id, String name, boolean indoor) implements Animal {
    }

    public record Dog(@PK Integer id, String name, int weight) implements Animal {
    }

    private DataSource dataSource;

    @BeforeEach
    void bindDataSource(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    private static List<String> statements(Runnable action) {
        var statements = new ArrayList<String>();
        SqlInterceptor.observe(sql -> statements.add(sql.statement().replaceAll("\\s+", " ")), action::run);
        return statements;
    }

    @Test
    void upsertWritesTheChangedAndTheNewEntities() {
        var animals = ORMTemplate.of(dataSource).entity(Animal.class);
        TransactionRunner.execute(TransactionOptions.defaults(), transaction -> {
            var cat = (Cat) animals.getById(1);
            var dog = (Dog) animals.getById(3);
            long count = animals.count();
            var statements = statements(() -> animals.upsert(List.of(
                    new Cat(cat.id(), cat.name(), cat.indoor()),
                    new Dog(dog.id(), "Bruno", dog.weight()),
                    new Cat(null, "Smokey", true))));
            assertEquals(List.of(
                    "UPDATE animal SET dtype = ?, name = ?, indoor = ?, weight = ? WHERE id = ?",
                    "INSERT INTO animal (dtype, name, indoor, weight) VALUES (?, ?, ?, ?)"), statements);
            assertEquals(new Cat(1, "Whiskers", true), animals.getById(1));
            assertEquals(new Dog(3, "Bruno", 30), animals.getById(3));
            assertEquals(count + 1, animals.count());
            return null;
        });
    }
}
