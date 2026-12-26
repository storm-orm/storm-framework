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
package st.orm.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static st.orm.Operator.EQUALS;
import static st.orm.Operator.IN;
import static st.orm.Operator.IS_NOT_NULL;
import static st.orm.core.template.SqlInterceptor.observe;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
import javax.sql.DataSource;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.JdbcTest;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import st.orm.Data;
import st.orm.DbTable;
import st.orm.Entity;
import st.orm.FK;
import st.orm.PK;
import st.orm.PersistenceException;
import st.orm.Projection;
import st.orm.ProjectionOf;
import st.orm.Ref;
import st.orm.core.ProjectionShapeIntegrationTest_.PetWithOwnerName_;
import st.orm.core.ProjectionShapeIntegrationTest_.PetWithOwnerRef_;
import st.orm.core.model.Owner;
import st.orm.core.model.Owner_;
import st.orm.core.model.Pet;
import st.orm.core.model.PetOwnerRef;
import st.orm.core.model.Pet_;
import st.orm.core.template.ORMTemplate;

/**
 * A projection of an entity chooses what a row holds, and its queries reach what the entity reaches.
 */
@ExtendWith(SpringExtension.class)
@ContextConfiguration(classes = IntegrationConfig.class)
@JdbcTest
public class ProjectionShapeIntegrationTest {

    @ProjectionOf(Owner.class)
    public record OwnerName(@PK Integer id, String firstName) implements Projection<Integer> {}

    /** An owner that a query selects, without its key. */
    @ProjectionOf(Owner.class)
    public record FirstName(String firstName) implements Data {}

    /** The foreign key of the entity, read as a projection of the owner. */
    @ProjectionOf(Pet.class)
    public record PetWithOwnerName(@PK Integer id, String name, @Nullable @FK OwnerName owner)
            implements Projection<Integer> {}

    /** The foreign key of the entity, read as its key alone. */
    @ProjectionOf(Pet.class)
    public record PetWithOwnerRef(@PK Integer id, String name, @Nullable @FK Ref<Owner> owner)
            implements Projection<Integer> {}

    /** The foreign key that the entity holds as a {@link Ref}, read as a projection of the owner. */
    @ProjectionOf(PetOwnerRef.class)
    public record PetWithInlineOwner(@PK Integer id, @Nullable @FK OwnerName owner) implements Projection<Integer> {}

    /** An entity that refers to a projection, inline and as a {@link Ref}. */
    @DbTable("pet")
    public record PetOfOwnerName(@PK Integer id, @Nullable @FK OwnerName owner) implements Entity<Integer> {}

    @DbTable("pet")
    public record PetOfOwnerNameRef(@PK Integer id, @Nullable @FK Ref<OwnerName> owner) implements Entity<Integer> {}

    @Autowired
    private DataSource dataSource;

    private ORMTemplate orm;
    private final List<String> statements = new ArrayList<>();

    @BeforeEach
    void setUp() {
        orm = ORMTemplate.of(dataSource);
    }

    private <T> T capture(Supplier<T> read) {
        statements.clear();
        return observe(sql -> statements.add(sql.statement().replaceAll("\\s+", " ")), read);
    }

    @Test
    void foreignKeyIsReadAsANarrowerProjection() {
        var pet = capture(() -> orm.projection(PetWithOwnerName.class).select()
                .where(PetWithOwnerName_.owner.firstName, EQUALS, "Betty")
                .getSingleResult());
        assertEquals(new PetWithOwnerName(1, "Leo", new OwnerName(1, "Betty")), pet);
        assertEquals(List.of("SELECT pwon.id, pwon.name, pwon.owner_id, \"on\".first_name FROM pet pwon "
                + "LEFT JOIN owner \"on\" ON pwon.owner_id = \"on\".id WHERE \"on\".first_name = ?"), statements);
    }

    /** The rows without the foreign key are part of the result unless a condition leaves them out. */
    @Test
    void conditionSelectsTheRowsThatHaveAForeignKey() {
        var pets = orm.projection(PetWithOwnerName.class);
        assertEquals(orm.entity(Pet.class).count(), pets.findAll().size());
        var withOwner = pets.select().where(PetWithOwnerName_.owner, IS_NOT_NULL);
        assertEquals(pets.findAll().stream().filter(pet -> pet.owner() != null).toList(), withOwner.getResultList());
        assertEquals(pets.count() - 1, pets.selectCount().where(PetWithOwnerName_.owner, IS_NOT_NULL).getSingleResult());
    }

    @Test
    void foreignKeyIsReadAsItsKey() {
        var pets = orm.projection(PetWithOwnerRef.class);
        var pet = capture(() -> pets.getById(1));
        assertEquals(new PetWithOwnerRef(1, "Leo", Ref.of(Owner.class, 1)), pet);
        assertEquals(List.of("SELECT pwor.id, pwor.name, pwor.owner_id FROM pet pwor WHERE pwor.id = ?"), statements);
        assertEquals(pet, pets.select().where(PetWithOwnerRef_.owner.firstName, EQUALS, "Betty").getSingleResult());
    }

    @Test
    void foreignKeyThatTheEntityHoldsAsARefIsReadInline() {
        assertEquals(new PetWithInlineOwner(1, new OwnerName(1, "Betty")),
                orm.projection(PetWithInlineOwner.class).getById(1));
    }

    @Test
    void entityRefersToAProjection() {
        var betty = new OwnerName(1, "Betty");
        assertEquals(new PetOfOwnerName(1, betty), orm.entity(PetOfOwnerName.class).getById(1));
        assertEquals(betty, orm.entity(PetOfOwnerNameRef.class).getById(1).owner().fetch());
    }

    @Test
    void widenedQueryReadsAColumnThatTheProjectionLeavesOut() {
        var names = capture(() -> orm.selectFrom(FirstName.class).widen()
                .where(Owner_.lastName, IN, List.of("Davis", "Franklin"))
                .orderBy(Owner_.telephone)
                .getResultList());
        assertEquals(List.of("George", "Betty", "Harold"), names.stream().map(FirstName::firstName).toList());
        assertEquals(List.of("SELECT fn.first_name FROM owner fn WHERE fn.last_name IN (?, ?) ORDER BY fn.telephone"),
                statements);
    }

    @Test
    void relatedRowsFilterAProjection() {
        var owners = capture(() -> orm.projection(OwnerName.class).select()
                .semiJoin(Pet.class).on(OwnerName.class)
                .where(Pet_.name, EQUALS, "Leo")
                .getResultList());
        assertEquals(List.of(new OwnerName(1, "Betty")), owners);
        assertEquals(List.of("SELECT \"on\".id, \"on\".first_name FROM owner \"on\" WHERE EXISTS ( SELECT 1 FROM pet p "
                + "WHERE p.owner_id = \"on\".id AND p.name = ? )"), statements);
        assertEquals(owners, orm.projection(OwnerName.class).select()
                .innerJoin(Pet.class).on(OwnerName.class)
                .where(Pet_.name, EQUALS, "Leo")
                .getResultList());
    }

    /** The key is what the foreign key of the other table refers to. */
    @Test
    void joinNeedsTheKeyOfTheProjection() {
        assertThrows(PersistenceException.class, () -> orm.selectFrom(FirstName.class)
                .innerJoin(Pet.class).on(FirstName.class)
                .getResultList());
    }
}
