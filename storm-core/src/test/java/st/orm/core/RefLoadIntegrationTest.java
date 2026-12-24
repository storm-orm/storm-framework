package st.orm.core;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static st.orm.core.template.SqlInterceptor.observe;

import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.JdbcTest;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import st.orm.NoResultException;
import st.orm.core.model.City;
import st.orm.core.template.ORMTemplate;

/**
 * Tests how an attached ref loads its record and holds on to it.
 */
@ExtendWith(SpringExtension.class)
@ContextConfiguration(classes = IntegrationConfig.class)
@JdbcTest
public class RefLoadIntegrationTest {

    @Autowired
    private DataSource dataSource;

    @Test
    public void aRefLoadsItsRecordOnceAndHoldsIt() {
        var cities = ORMTemplate.of(dataSource).entity(City.class);
        var ref = cities.ref(1);
        assertNull(ref.getOrNull());
        assertFalse(ref.isLoaded());
        var queries = new AtomicInteger();
        observe(sql -> queries.incrementAndGet(), () -> {
            City city = ref.fetch();
            assertEquals(1, city.id());
            assertSame(city, ref.fetch());
            assertSame(city, ref.getOrNull());
        });
        assertTrue(ref.isLoaded());
        assertEquals(1, queries.get());
    }

    @Test
    public void aRefOfARecordHoldsItWithoutAQuery() {
        var cities = ORMTemplate.of(dataSource).entity(City.class);
        City city = cities.getById(1);
        var ref = cities.ref(city);
        observe(sql -> {
            throw new AssertionError("Unexpected query: " + sql.statement());
        }, () -> {
            assertSame(city, ref.getOrNull());
            assertSame(city, ref.fetch());
        });
    }

    @Test
    public void aRefWhoseLoadFailsStaysUnloaded() {
        var ref = ORMTemplate.of(dataSource).entity(City.class).ref(-1);
        assertThrows(NoResultException.class, ref::fetch);
        assertFalse(ref.isLoaded());
    }

    @Test
    public void concurrentFetchesReturnTheSameRecord() throws Exception {
        var ref = ORMTemplate.of(dataSource).entity(City.class).ref(1);
        // Both threads have found the ref unloaded and are about to query before either stores its record.
        var bothQuery = new CyclicBarrier(2);
        Callable<City> fetch = () -> observe(sql -> await(bothQuery), ref::fetch);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(fetch);
            var second = executor.submit(fetch);
            assertSame(first.get(), second.get());
            assertSame(first.get(), ref.getOrNull());
        }
    }

    private static void await(CyclicBarrier barrier) {
        try {
            barrier.await(10, SECONDS);
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }
}
