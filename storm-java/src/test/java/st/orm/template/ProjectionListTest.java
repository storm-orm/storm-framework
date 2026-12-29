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
package st.orm.template;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static st.orm.Operator.EQUALS;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;
import javax.sql.DataSource;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import st.orm.FK;
import st.orm.Metamodel;
import st.orm.PK;
import st.orm.Pageable;
import st.orm.PersistenceException;
import st.orm.Projected;
import st.orm.Projection;
import st.orm.ProjectionOf;
import st.orm.Scrollable;
import st.orm.core.template.SqlInterceptor;
import st.orm.template.model.Owner;
import st.orm.template.model.Pet;
import st.orm.template.model.PetType;
import st.orm.template.model.Visit;

/** A projection reads its lists through the Java API. */
@ExtendWith(SpringExtension.class)
@ContextConfiguration(classes = IntegrationConfig.class)
@SpringBootTest
@Sql("/data.sql")
public class ProjectionListTest {

    @ProjectionOf(Visit.class)
    public record VisitItem(@PK Integer id) implements Projection<Integer> {}

    @ProjectionOf(Pet.class)
    public record PetItem(@PK Integer id, String name, @FK PetType type, @Projected(through = Visit.class, joined = true) List<VisitItem> visits)
            implements Projection<Integer> {}

    @ProjectionOf(Owner.class)
    public record OwnerItem(@PK Integer id, String firstName, List<PetItem> pets) implements Projection<Integer> {}

    /** Its generated metamodel has the fields of the projection, whose columns are those the paths lead to. */
    @ProjectionOf(Pet.class)
    public record PetSummary(@PK Integer id,
                             @Projected("name") String petName,
                             @Nullable @Projected("owner.lastName") String ownerLastName,
                             @Nullable @Projected("owner.address.city.name") String cityName) implements Projection<Integer> {}

    @Autowired
    private DataSource dataSource;

    private final List<String> statements = new ArrayList<>();

    private <T> T capture(Supplier<T> supplier) {
        statements.clear();
        return SqlInterceptor.observe(sql -> statements.add(sql.statement()), supplier);
    }

    @Test
    void joinedListIsReadWithTheRowsThatHoldIt() {
        var owners = ORMTemplate.of(dataSource).projection(OwnerItem.class);
        var all = capture(owners::findAll);
        // The owners, and the pets with their visits.
        assertEquals(2, statements.size(), statements::toString);
        assertEquals(10, all.size());
        var id = ProjectionListTest_.OwnerItem_.id;
        assertEquals(all.subList(0, 3), owners.page(Pageable.ofSize(3).sortBy(id)).content());
        assertEquals(all.subList(0, 3), owners.slice(Pageable.ofSize(3).sortBy(id)).content());
        assertEquals(all.subList(0, 3), owners.scroll(Scrollable.of(id, 3)).content());
        var jean = owners.select().where(ProjectionListTest_.OwnerItem_.firstName, EQUALS, "Jean").getSingleResult();
        assertEquals(List.of("Samantha", "Max"), jean.pets().stream().map(PetItem::name).toList());
        assertEquals("cat", jean.pets().getFirst().type().name());
        assertEquals(2, jean.pets().getFirst().visits().size());
    }

    @Test
    void repositoryOfTheEntitySelectsItsProjections() {
        var orm = ORMTemplate.of(dataSource);
        var owners = orm.entity(Owner.class);
        assertEquals(orm.projection(OwnerItem.class).findById(6), owners.select(OwnerItem.class).where(6).getOptionalResult());
        assertEquals(Optional.empty(), owners.select(OwnerItem.class).where(100).getOptionalResult());
        var davis = capture(() -> owners.select(OwnerItem.class)
                .where(Metamodel.<Owner, String>of(Owner.class, "lastName"), EQUALS, "Davis")
                .orderBy(Metamodel.<Owner, String>of(Owner.class, "firstName"))
                .getResultList());
        assertEquals(List.of("Betty", "Harold"), davis.stream().map(OwnerItem::firstName).toList());
        // The owners, and the pets with their visits.
        assertEquals(2, statements.size(), statements::toString);
        // A pet can be without an owner, and such a pet yields no row.
        var ownersOfPets = orm.selectFrom(Pet.class, OwnerItem.class);
        assertEquals(12, ownersOfPets.getResultList().size());
        assertEquals(12, ownersOfPets.getResultCount());
    }

    @Test
    void componentReadsTheColumnItsPathLeadsTo() {
        var orm = ORMTemplate.of(dataSource);
        var expected = List.of(new PetSummary(7, "Samantha", "Coleman", "Monona"), new PetSummary(8, "Max", "Coleman", "Monona"));
        var summaries = orm.projection(PetSummary.class).select()
                .where(ProjectionListTest_.PetSummary_.cityName, EQUALS, "Monona")
                .orderBy(ProjectionListTest_.PetSummary_.id);
        var ofColeman = capture(() -> summaries.getResultList()).stream()
                .filter(pet -> "Coleman".equals(pet.ownerLastName())).toList();
        assertEquals(1, statements.size(), statements::toString);
        assertEquals(expected, ofColeman);
        assertEquals(ofColeman, orm.entity(Pet.class).select(PetSummary.class)
                .where(Metamodel.<Pet, String>of(Pet.class, "owner.lastName"), EQUALS, "Coleman")
                .orderBy(Metamodel.<Pet, Integer>of(Pet.class, "id"))
                .getResultList());
    }

    @Test
    void streamIsRefusedBeforeAStatementRuns() {
        var select = ORMTemplate.of(dataSource).projection(OwnerItem.class).select();
        var exception = capture(() -> assertThrows(PersistenceException.class, select::getResultStream));
        assertTrue(exception.getMessage().contains("OwnerItem.pets is a list"), exception.getMessage());
        assertEquals(List.of(), statements);
    }
}
