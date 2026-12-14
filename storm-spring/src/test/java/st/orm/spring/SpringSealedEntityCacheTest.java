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
package st.orm.spring;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.springframework.transaction.TransactionDefinition.ISOLATION_REPEATABLE_READ;
import static st.orm.Polymorphic.Strategy.JOINED;
import static st.orm.TransactionIsolation.REPEATABLE_READ;
import static st.orm.template.Transactions.transaction;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.jdbc.DataSourceBuilder;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import st.orm.DbTable;
import st.orm.Discriminator;
import st.orm.Entity;
import st.orm.PK;
import st.orm.Polymorphic;
import st.orm.TransactionOptions;
import st.orm.core.spi.CacheRetention;
import st.orm.core.spi.EntityCache;
import st.orm.repository.EntityRepository;
import st.orm.spring.impl.EntityCaches;
import st.orm.template.ORMTemplate;

/**
 * A sealed entity is read as one of its subtypes and written through the repository of its sealed type. Inside a
 * Spring transaction, whether Storm opened it or joined it, an update is followed by a read of what was written.
 */
class SpringSealedEntityCacheTest {

    @Discriminator
    @DbTable("animal")
    public sealed interface Animal extends Entity<Integer> permits Cat, Dog {
    }

    public record Cat(@PK Integer id, String name, boolean indoor) implements Animal {
    }

    public record Dog(@PK Integer id, String name, int weight) implements Animal {
    }

    @Discriminator
    @Polymorphic(JOINED)
    @DbTable("joined_animal")
    public sealed interface JoinedAnimal extends Entity<Integer> permits JoinedCat, JoinedDog {
    }

    @DbTable("joined_cat")
    public record JoinedCat(@PK Integer id, String name, boolean indoor) implements JoinedAnimal {
    }

    @DbTable("joined_dog")
    public record JoinedDog(@PK Integer id, String name, int weight) implements JoinedAnimal {
    }

    private DataSourceTransactionManager transactionManager;
    private EntityRepository<Animal, Integer> animals;
    private EntityRepository<JoinedAnimal, Integer> joinedAnimals;

    @BeforeEach
    void setUp() {
        DataSource dataSource = DataSourceBuilder.create()
                .url("jdbc:h2:mem:sealedcachetest;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=false")
                .username("sa")
                .password("")
                .driverClassName("org.h2.Driver")
                .build();
        var jdbc = new JdbcTemplate(dataSource);
        jdbc.execute("drop table if exists animal");
        jdbc.execute("create table animal (id integer auto_increment, dtype varchar(50) not null, "
                + "name varchar(255), indoor boolean, weight integer, primary key (id))");
        jdbc.execute("insert into animal (dtype, name, indoor) values ('Cat', 'Whiskers', true)");
        jdbc.execute("insert into animal (dtype, name, weight) values ('Dog', 'Rex', 30)");
        jdbc.execute("drop table if exists joined_cat");
        jdbc.execute("drop table if exists joined_dog");
        jdbc.execute("drop table if exists joined_animal");
        jdbc.execute("create table joined_animal (id integer auto_increment, dtype varchar(50) not null, "
                + "name varchar(255), primary key (id))");
        jdbc.execute("create table joined_cat (id integer not null, indoor boolean not null, primary key (id))");
        jdbc.execute("create table joined_dog (id integer not null, weight integer not null, primary key (id))");
        jdbc.execute("insert into joined_animal (dtype, name) values ('JoinedCat', 'Whiskers')");
        jdbc.execute("insert into joined_cat (id, indoor) values (1, true)");
        jdbc.execute("insert into joined_animal (dtype, name) values ('JoinedDog', 'Rex')");
        jdbc.execute("insert into joined_dog (id, weight) values (2, 30)");
        transactionManager = new DataSourceTransactionManager(dataSource);
        ORMTemplate orm = SpringOrmTemplate.of(dataSource, () -> List.of(transactionManager));
        animals = orm.entity(Animal.class);
        joinedAnimals = orm.entity(JoinedAnimal.class);
    }

    private static TransactionOptions repeatableRead() {
        return TransactionOptions.defaults().withIsolation(REPEATABLE_READ);
    }

    private TransactionTemplate springRepeatableRead() {
        var springTransaction = new TransactionTemplate(transactionManager);
        springTransaction.setIsolationLevel(ISOLATION_REPEATABLE_READ);
        return springTransaction;
    }

    private void updateAndReadBack() {
        // The transaction returns the instance it holds.
        assertSame(animals.getById(1), animals.getById(1));
        assertEquals(new Cat(1, "Whiskers", true), animals.getById(1));
        animals.update(new Cat(1, "Shadow", false));
        assertEquals(new Cat(1, "Shadow", false), animals.getById(1));
        assertEquals(new Dog(2, "Rex", 30), animals.getById(2));
        animals.update(new Cat(2, "Rex", true));
        assertEquals(new Cat(2, "Rex", true), animals.getById(2));
        // A reference resolves to the instance the transaction holds.
        assertSame(animals.getById(2), animals.ref(2).fetch());
    }

    private void updateJoinedAndReadBack() {
        // The transaction returns the instance it holds.
        assertSame(joinedAnimals.getById(1), joinedAnimals.getById(1));
        assertEquals(new JoinedCat(1, "Whiskers", true), joinedAnimals.getById(1));
        joinedAnimals.update(new JoinedCat(1, "Shadow", false));
        assertEquals(new JoinedCat(1, "Shadow", false), joinedAnimals.getById(1));
        assertEquals(new JoinedDog(2, "Rex", 30), joinedAnimals.getById(2));
        joinedAnimals.update(List.of(new JoinedDog(2, "Bruno", 12)));
        assertEquals(new JoinedDog(2, "Bruno", 12), joinedAnimals.getById(2));
    }

    @Test
    void updateIsReadBackInATransactionStormOpens() {
        transaction(repeatableRead(), tx -> {
            updateAndReadBack();
            return null;
        });
    }

    @Test
    void joinedUpdateIsReadBackInATransactionStormOpens() {
        transaction(repeatableRead(), tx -> {
            updateJoinedAndReadBack();
            return null;
        });
    }

    @Test
    void updateIsReadBackInATransactionStormJoins() {
        springRepeatableRead().executeWithoutResult(status -> updateAndReadBack());
    }

    @Test
    void joinedUpdateIsReadBackInATransactionStormJoins() {
        springRepeatableRead().executeWithoutResult(status -> updateJoinedAndReadBack());
    }

    @Test
    void entityCachesKeepACacheUnderTheTypeItIsAskedFor() {
        Map<Class<?>, EntityCache<?, ?>> caches = new HashMap<>();
        assertNull(EntityCaches.findEntityCache(caches, Animal.class));
        assertThrows(IllegalStateException.class, () -> EntityCaches.getEntityCache(caches, Animal.class));
        EntityCache<?, ?> cache = EntityCaches.entityCache(caches, Animal.class, CacheRetention.DEFAULT);
        assertSame(cache, EntityCaches.findEntityCache(caches, Animal.class));
        assertSame(cache, EntityCaches.getEntityCache(caches, Animal.class));
    }

    @Test
    void entityCachesRefuseASubtypeOfASealedEntity() {
        Map<Class<?>, EntityCache<?, ?>> caches = new HashMap<>();
        assertThrows(IllegalArgumentException.class,
                () -> EntityCaches.entityCache(caches, Cat.class, CacheRetention.DEFAULT));
        assertThrows(IllegalArgumentException.class, () -> EntityCaches.getEntityCache(caches, Cat.class));
        assertThrows(IllegalArgumentException.class, () -> EntityCaches.findEntityCache(caches, Cat.class));
    }
}
