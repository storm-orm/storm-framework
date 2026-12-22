package st.orm.core.template.impl;

import static java.util.Objects.requireNonNull;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static st.orm.StormConfig.ENTITY_CACHE_RETENTION;
import static st.orm.StormConfig.UPDATE_DEFAULT_MODE;
import static st.orm.UpdateMode.ENTITY;
import static st.orm.UpdateMode.OFF;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import javax.sql.DataSource;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.JdbcTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.springframework.transaction.annotation.Transactional;
import st.orm.DynamicUpdate;
import st.orm.Entity;
import st.orm.PK;
import st.orm.StormConfig;
import st.orm.core.IntegrationConfig;
import st.orm.core.model.City;
import st.orm.core.model.polymorphic.Animal;
import st.orm.core.model.polymorphic.Cat;
import st.orm.core.spi.CacheRetention;
import st.orm.core.spi.EntityCache;
import st.orm.core.spi.EntityCacheImpl;
import st.orm.core.spi.TransactionContext;
import st.orm.core.template.ORMTemplate;

/**
 * A query caches the entities it reads as the configuration of its template says, the configuration the repository
 * that writes them reads: the retention of a cache the query creates, and whether a row is kept for the dirty check
 * of its update mode.
 */
@ExtendWith(SpringExtension.class)
@ContextConfiguration(classes = IntegrationConfig.class)
@JdbcTest
public class QueryEntityCachesTest {

    @Autowired
    private DataSource dataSource;

    @DynamicUpdate(OFF)
    public record UncheckedCity(@PK Integer id, String name) implements Entity<Integer> {
    }

    @DynamicUpdate(ENTITY)
    public record CheckedCity(@PK Integer id, String name) implements Entity<Integer> {
    }

    /**
     * A transaction context that holds its caches and records the caches asked for and the retention each was asked
     * with.
     */
    @SuppressWarnings("unchecked")
    private static final class RecordingContext implements TransactionContext {

        private final boolean repeatableRead;
        private final boolean transactionReadOnly;
        private final Map<Class<?>, EntityCache<?, ?>> caches = new HashMap<>();
        private final List<Class<?>> types = new ArrayList<>();
        private final List<CacheRetention> retentions = new ArrayList<>();

        private RecordingContext(boolean repeatableRead) {
            this(repeatableRead, false);
        }

        private RecordingContext(boolean repeatableRead, boolean transactionReadOnly) {
            this.repeatableRead = repeatableRead;
            this.transactionReadOnly = transactionReadOnly;
        }

        @Override
        public boolean isRepeatableRead() {
            return repeatableRead;
        }

        @Override
        public boolean isTransactionReadOnly() {
            return transactionReadOnly;
        }

        @Override
        public EntityCache<? extends Entity<?>, ?> entityCache(Class<? extends Entity<?>> entityType,
                                                               CacheRetention retention) {
            types.add(entityType);
            retentions.add(retention);
            return (EntityCache<? extends Entity<?>, ?>) EntityCacheImpl.entityCache(caches, entityType, retention);
        }

        @Override
        public EntityCache<? extends Entity<?>, ?> getEntityCache(Class<? extends Entity<?>> entityType) {
            throw new UnsupportedOperationException();
        }

        @Override
        public @Nullable EntityCache<? extends Entity<?>, ?> findEntityCache(Class<? extends Entity<?>> entityType) {
            return (EntityCache<? extends Entity<?>, ?>) caches.get(entityType);
        }

        @Override
        public void clearAllEntityCaches() {
            throw new UnsupportedOperationException();
        }

        @Override
        public <T> Decorator<T> getDecorator(Class<T> resourceType) {
            throw new UnsupportedOperationException();
        }
    }

    private static QueryEntityCaches caches(RecordingContext context, Map<String, String> properties) {
        return requireNonNull(QueryEntityCaches.of(context, StormConfig.of(properties)));
    }

    @Test
    void noCachesOutsideATransaction() {
        assertNull(QueryEntityCaches.of(null, StormConfig.of(Map.of())));
    }

    @Test
    void cacheIsCreatedWithTheRetentionOfTheTemplate() {
        var context = new RecordingContext(false);
        assertNotNull(caches(context, Map.of(ENTITY_CACHE_RETENTION, "light")).get(City.class));
        assertEquals(List.of(CacheRetention.LIGHT), context.retentions);
    }

    @Test
    void cacheIsCreatedWithDefaultRetentionWhenTheTemplateSetsNone() {
        var context = new RecordingContext(false);
        assertNotNull(caches(context, Map.of()).get(City.class));
        assertEquals(List.of(CacheRetention.DEFAULT), context.retentions);
    }

    @Test
    void rowsAreNotKeptWhenTheTemplateTurnsDirtyCheckingOff() {
        var context = new RecordingContext(false);
        var caches = caches(context, Map.of(UPDATE_DEFAULT_MODE, "OFF"));
        assertNull(caches.get(City.class));
        assertNull(caches.get(City.class));
        assertEquals(List.of(), context.types);
    }

    @Test
    void rowsAreKeptInACacheAnotherTemplateCreated() {
        var context = new RecordingContext(false);
        var held = context.entityCache(City.class, CacheRetention.DEFAULT);
        assertSame(held, caches(context, Map.of(UPDATE_DEFAULT_MODE, "OFF")).get(City.class));
        assertEquals(List.of(City.class), context.types);
    }

    @Test
    void cacheAnotherTemplateCreatesWhileTheRowsAreReadIsKeptFromThen() {
        var context = new RecordingContext(false);
        var caches = caches(context, Map.of(UPDATE_DEFAULT_MODE, "OFF"));
        assertNull(caches.get(City.class));
        var held = context.entityCache(City.class, CacheRetention.DEFAULT);
        assertSame(held, caches.get(City.class));
        assertSame(held, caches.get(City.class));
    }

    @Test
    void updateModeOfTheEntityOverridesTheTemplate() {
        var context = new RecordingContext(false);
        assertNotNull(caches(context, Map.of(UPDATE_DEFAULT_MODE, "OFF")).get(CheckedCity.class));
        assertNull(caches(context, Map.of()).get(UncheckedCity.class));
        assertEquals(List.of(CheckedCity.class), context.types);
    }

    @Test
    void rowsAreKeptForIdentityAtRepeatableReadWhateverTheUpdateMode() {
        var context = new RecordingContext(true);
        assertNotNull(caches(context, Map.of(UPDATE_DEFAULT_MODE, "OFF")).get(UncheckedCity.class));
        assertEquals(List.of(UncheckedCity.class), context.types);
    }

    @Test
    void rowsAreNotKeptForTheDirtyCheckInAReadOnlyTransaction() {
        var context = new RecordingContext(false, true);
        assertNull(caches(context, Map.of()).get(City.class));
        assertNull(caches(context, Map.of(UPDATE_DEFAULT_MODE, "FIELD")).get(City.class));
        assertNull(caches(context, Map.of(UPDATE_DEFAULT_MODE, "OFF")).get(CheckedCity.class));
        assertEquals(List.of(), context.types);
    }

    @Test
    void rowsAreKeptForIdentityAtRepeatableReadInAReadOnlyTransaction() {
        var context = new RecordingContext(true, true);
        assertNotNull(caches(context, Map.of()).get(City.class));
        assertEquals(List.of(City.class), context.types);
    }

    @Test
    void readInAReadOnlyTransactionKeepsACacheTheTransactionHoldsCurrent() {
        var context = new RecordingContext(false, true);
        var caches = caches(context, Map.of());
        assertNull(caches.get(City.class));
        var held = context.entityCache(City.class, CacheRetention.DEFAULT);
        assertSame(held, caches.get(City.class));
        assertSame(held, caches(context, Map.of()).get(City.class));
    }

    @Test
    void cacheIsResolvedOncePerType() {
        var context = new RecordingContext(false);
        var caches = caches(context, Map.of());
        var city = caches.get(City.class);
        assertSame(city, caches.get(City.class));
        assertNotNull(caches.get(CheckedCity.class));
        assertEquals(List.of(City.class, CheckedCity.class), context.types);
    }

    @Test
    void subtypeOfASealedEntityIsKeptUnderItsSealedType() {
        var context = new RecordingContext(false);
        assertNotNull(caches(context, Map.of()).get(Cat.class));
        assertEquals(List.of(Animal.class), context.types);
    }

    private static @Nullable EntityCache<? extends Entity<?>, ?> cityCacheAfterRead(ORMTemplate orm) {
        orm.entity(City.class).select().getResultList();
        return requireNonNull(TransactionScope.peekContext(orm.transactionTemplateProvider()))
                .findEntityCache(City.class);
    }

    @Transactional
    @Test
    void queryKeepsRowsForTheDirtyCheckOfTheTemplate() {
        assertNotNull(cityCacheAfterRead(ORMTemplate.of(dataSource)));
    }

    @Transactional
    @Test
    void queryFollowsTheUpdateModeOfItsTemplate() {
        var orm = ORMTemplate.of(dataSource, StormConfig.of(Map.of(UPDATE_DEFAULT_MODE, "OFF")));
        assertNull(cityCacheAfterRead(orm));
    }

    @Transactional
    @Test
    void readThroughATemplateWithoutDirtyCheckingKeepsTheCacheOfAnotherCurrent() {
        var checked = ORMTemplate.of(dataSource).entity(City.class);
        var unchecked = ORMTemplate.of(dataSource, StormConfig.of(Map.of(UPDATE_DEFAULT_MODE, "OFF")))
                .entity(City.class);
        var jdbc = new JdbcTemplate(dataSource);
        var city = checked.getById(1);
        // A change Storm does not see, as another transaction's commit is at READ_COMMITTED.
        jdbc.update("UPDATE city SET name = 'Elsewhere' WHERE id = 1");
        assertEquals("Elsewhere", unchecked.getById(1).name());
        // Written back as first read, the row differs from what was last read, so the update is not skipped.
        checked.update(city);
        assertEquals(city.name(), jdbc.queryForObject("SELECT name FROM city WHERE id = 1", String.class));
    }
}
