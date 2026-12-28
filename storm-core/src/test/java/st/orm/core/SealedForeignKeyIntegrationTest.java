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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static st.orm.GenerationStrategy.NONE;
import static st.orm.Operator.EQUALS;
import static st.orm.Operator.GREATER_THAN;
import static st.orm.Operator.IN;
import static st.orm.core.template.SqlInterceptor.observe;
import static st.orm.core.template.TemplateString.raw;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.JdbcTest;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import st.orm.Discriminator;
import st.orm.Entity;
import st.orm.Metamodel;
import st.orm.PK;
import st.orm.PersistenceException;
import st.orm.Ref;
import st.orm.Scrollable;
import st.orm.core.model.Pet;
import st.orm.core.model.PetType;
import st.orm.core.model.Pet_;
import st.orm.core.model.Vet;
import st.orm.core.model.polymorphic.Animal;
import st.orm.core.model.polymorphic.Animal_;
import st.orm.core.model.polymorphic.Cat;
import st.orm.core.model.polymorphic.Cat_;
import st.orm.core.model.polymorphic.Checkup;
import st.orm.core.model.polymorphic.Checkup_;
import st.orm.core.model.polymorphic.JoinedCheckup;
import st.orm.core.model.polymorphic.JoinedSurgery;
import st.orm.core.model.polymorphic.JoinedSurgery_;
import st.orm.core.model.polymorphic.JoinedTreatment;
import st.orm.core.model.polymorphic.JoinedTreatment_;
import st.orm.core.model.polymorphic.Outcome;
import st.orm.core.model.polymorphic.Surgery;
import st.orm.core.model.polymorphic.Surgery_;
import st.orm.core.model.polymorphic.Treatment;
import st.orm.core.model.polymorphic.Treatment_;
import st.orm.core.spi.TypeDiscovery;
import st.orm.core.template.Column;
import st.orm.core.template.ORMTemplate;
import st.orm.core.template.Templates;

/**
 * Foreign keys declared by the subtypes of a sealed entity, and a subtype of a single-table hierarchy as an entity of
 * its own.
 */
@ExtendWith(SpringExtension.class)
@ContextConfiguration(classes = IntegrationConfig.class)
@JdbcTest
public class SealedForeignKeyIntegrationTest {

    @Autowired
    private DataSource dataSource;

    private final List<String> statements = new ArrayList<>();

    private ORMTemplate orm() {
        return ORMTemplate.of(dataSource);
    }

    private <T> T capture(Supplier<T> query) {
        statements.clear();
        return observe(sql -> statements.add(sql.statement()), query);
    }

    private String statement() {
        return statements.getFirst().replaceAll("\\s+", " ");
    }

    // Single-Table: the sealed type.

    @Test
    public void sealedModelMapsForeignKeysAsForeignKeyColumns() {
        var model = orm().model(Treatment.class);
        var names = model.declaredColumns().stream().map(Column::name).toList();
        assertEquals(List.of("kind", "id", "pet_id", "treatment_date", "vet_id", "notes", "surgeon_id", "duration", "outcome"), names);
        var byName = model.declaredColumns().stream().collect(java.util.stream.Collectors.toMap(Column::name, c -> c));
        assertTrue(byName.get("pet_id").foreignKey());
        assertFalse(byName.get("pet_id").nullable(), "Every subtype declares the pet.");
        assertTrue(byName.get("vet_id").foreignKey());
        assertTrue(byName.get("vet_id").ref());
        assertTrue(byName.get("surgeon_id").foreignKey());
        assertTrue(byName.get("surgeon_id").nullable(), "A checkup row holds no surgeon.");
        assertTrue(byName.get("duration").nullable(), "A checkup row holds no duration.");
        assertTrue(model.columns().stream().map(Column::name).anyMatch("last_name"::equals), "The surgeon's columns are selected.");
    }

    @Test
    public void selectSealedTypeJoinsTheForeignKeys() {
        var treatments = capture(() -> orm().entity(Treatment.class).select().getResultList());
        String sql = statement();
        assertTrue(sql.contains("INNER JOIN pet"), sql);
        assertTrue(sql.contains("LEFT JOIN vet"), sql);
        assertTrue(sql.contains("LEFT JOIN owner"), sql);
        assertFalse(sql.contains(".pet,") || sql.contains(".surgeon,"), sql);
        assertEquals(4, treatments.size());
        var checkup = assertInstanceOf(Checkup.class, treatments.get(0));
        assertEquals("Leo", checkup.pet().name());
        assertNotNull(checkup.pet().owner());
        assertEquals(1, checkup.vet().id());
        assertFalse(checkup.vet().isLoaded());
        assertEquals("Healthy", checkup.notes());
        var unassigned = assertInstanceOf(Checkup.class, treatments.get(1));
        assertNull(unassigned.vet());
        var surgery = assertInstanceOf(Surgery.class, treatments.get(2));
        assertEquals("Rosy", surgery.pet().name());
        assertEquals("Leary", surgery.surgeon().lastName());
        assertEquals(90, surgery.duration());
    }

    @Test
    public void findByIdOnSealedTypeHydratesTheSubtypeForeignKey() {
        var surgery = orm().entity(Treatment.class).findById(3).orElseThrow();
        assertInstanceOf(Surgery.class, surgery);
        assertEquals("Leary", ((Surgery) surgery).surgeon().lastName());
    }

    @Test
    public void insertThroughSealedTypeWritesForeignKeyColumns() {
        var treatments = orm().entity(Treatment.class);
        var pet = orm().entity(Pet.class).getById(2);
        var vet = orm().entity(Vet.class).getById(4);
        var surgeryId = treatments.insertAndFetchId(new Surgery(null, pet, LocalDate.of(2024, 5, 1), vet, 30, null));
        var checkupId = treatments.insertAndFetchId(new Checkup(null, pet, LocalDate.of(2024, 5, 2), Ref.of(vet), "Fine"));
        var surgery = assertInstanceOf(Surgery.class, treatments.getById(surgeryId));
        assertEquals("Basil", surgery.pet().name());
        assertEquals("Ortega", surgery.surgeon().lastName());
        var checkup = assertInstanceOf(Checkup.class, treatments.getById(checkupId));
        assertEquals(4, checkup.vet().id());
        assertEquals("Fine", checkup.notes());
    }

    @Test
    public void batchInsertThroughSealedTypeBindsForeignKeys() {
        var treatments = orm().entity(Treatment.class);
        var pet = orm().entity(Pet.class).getById(1);
        var vet = orm().entity(Vet.class).getById(5);
        long before = treatments.count();
        treatments.insert(List.of(
                new Surgery(null, pet, LocalDate.of(2024, 6, 1), vet, 20, null),
                new Checkup(null, pet, LocalDate.of(2024, 6, 2), null, "Batch")));
        assertEquals(before + 2, treatments.count());
        var inserted = treatments.select().where(Treatment_.treatmentDate, GREATER_THAN, LocalDate.of(2024, 5, 31)).getResultList();
        assertEquals(2, inserted.size());
        assertEquals("Stevens", assertInstanceOf(Surgery.class, inserted.get(0)).surgeon().lastName());
        assertNull(assertInstanceOf(Checkup.class, inserted.get(1)).vet());
    }

    @Test
    public void updateThroughSealedTypeWritesForeignKeyColumns() {
        var treatments = orm().entity(Treatment.class);
        var surgery = (Surgery) treatments.getById(3);
        var vet = orm().entity(Vet.class).getById(6);
        treatments.update(new Surgery(surgery.id(), surgery.pet(), surgery.treatmentDate(), vet, 120, null));
        var updated = (Surgery) treatments.getById(3);
        assertEquals("Jenkins", updated.surgeon().lastName());
        assertEquals(120, updated.duration());
    }

    @Test
    public void insertUnsavedForeignKeyThroughSealedTypeIsRefused() {
        var treatments = orm().entity(Treatment.class);
        var pet = orm().entity(Pet.class).getById(1);
        var exception = assertThrows(PersistenceException.class,
                () -> treatments.insert(new Surgery(null, pet, LocalDate.of(2024, 7, 1), new Vet(0, "New", "Vet"), 10, null)));
        assertTrue(exception.getMessage().contains("default primary key"), exception.getMessage());
    }

    @Test
    public void whereOnSealedMetamodelForeignKey() {
        var pet = orm().entity(Pet.class).getById(1);
        var treatments = capture(() -> orm().entity(Treatment.class).select()
                .where(Treatment_.pet, EQUALS, pet)
                .getResultList());
        assertTrue(statement().contains("pet_id = ?"), statement());
        assertEquals(2, treatments.size());
        assertTrue(treatments.stream().allMatch(it -> it.pet().id() == 1));
    }

    @Test
    public void whereOnSealedMetamodelThroughForeignKey() {
        var treatments = orm().entity(Treatment.class).select()
                .where(Treatment_.pet.name, EQUALS, "Rosy")
                .getResultList();
        assertEquals(1, treatments.size());
        assertInstanceOf(Surgery.class, treatments.getFirst());
    }

    @Test
    public void whereOnRuntimeMetamodelThroughForeignKey() {
        Metamodel<Treatment, String> ownerLastName = Metamodel.of(Treatment.class, "pet.owner.lastName");
        var treatments = orm().entity(Treatment.class).select()
                .where(ownerLastName, EQUALS, "Franklin")
                .getResultList();
        assertEquals(1, treatments.size());
        assertEquals("Basil", treatments.getFirst().pet().name());
        Metamodel<Treatment, Pet> pet = Metamodel.of(Treatment.class, "pet");
        assertEquals(2, orm().entity(Treatment.class).select()
                .where(pet, EQUALS, orm().entity(Pet.class).getById(1))
                .getResultList().size());
    }

    @Test
    public void whereOnSubtypeMetamodelInSealedQuery() {
        var vet = orm().entity(Vet.class).getById(2);
        var surgeries = orm().entity(Treatment.class).select()
                .where(Surgery_.surgeon, EQUALS, vet)
                .getResultList();
        assertEquals(1, surgeries.size());
        assertEquals(90, assertInstanceOf(Surgery.class, surgeries.getFirst()).duration());
        // A common field through a subtype other than the first declaring it resolves as well.
        var ofLeo = orm().entity(Treatment.class).select()
                .where(Surgery_.pet.name, EQUALS, "Leo")
                .getResultList();
        assertEquals(2, ofLeo.size());
        var checkups = orm().entity(Treatment.class).select()
                .where(Checkup_.notes, EQUALS, "Shots")
                .getResultList();
        assertEquals(1, checkups.size());
    }

    @Test
    @SuppressWarnings("unchecked")
    public void whereOnRuntimeSubtypeMetamodelInSealedQuery() {
        Metamodel<Surgery, String> petName = Metamodel.of(Surgery.class, "pet.name");
        assertEquals(2, orm().entity(Treatment.class).select().where(petName, EQUALS, "Leo").getResultList().size());
        Metamodel<Surgery, Vet> surgeon = Metamodel.of(Surgery.class, "surgeon");
        assertEquals(1, orm().entity(Treatment.class).select()
                .where(surgeon, EQUALS, orm().entity(Vet.class).getById(2))
                .getResultList().size());
        // A path rooted at a joined table resolves in that table.
        Metamodel<Treatment, String> joined = (Metamodel<Treatment, String>) (Metamodel<?, ?>) Metamodel.of(Pet.class, "name");
        assertEquals(2, orm().entity(Treatment.class).select().where(joined, EQUALS, "Leo").getResultList().size());
    }

    @Test
    public void batchRemoveThroughSealedTypeRemovesBothKinds() {
        var treatments = orm().entity(Treatment.class);
        var all = treatments.select().getResultList();
        treatments.remove(all);
        assertEquals(0, treatments.count());
    }

    // Single-Table: a subtype as an entity of its own.

    @Test
    public void subtypeRepositorySelectsItsOwnRows() {
        var surgeries = capture(() -> orm().entity(Surgery.class).select().getResultList());
        String sql = statement();
        assertTrue(sql.contains("FROM treatment"), sql);
        assertTrue(sql.contains("WHERE") && sql.contains(".kind = ?"), sql);
        assertTrue(sql.contains("INNER JOIN vet"), sql);
        assertEquals(2, surgeries.size());
        assertEquals(List.of("Leary", "Douglas"), surgeries.stream().map(it -> it.surgeon().lastName()).toList());
        assertEquals(2, orm().entity(Checkup.class).count());
        assertEquals(2, orm().entity(Surgery.class).count());
    }

    @Test
    public void subtypeRepositoryFindsItsOwnRowsById() {
        var surgeries = orm().entity(Surgery.class);
        assertTrue(surgeries.findById(1).isEmpty(), "Row 1 is a checkup.");
        var surgery = surgeries.getById(3);
        assertEquals("Rosy", surgery.pet().name());
        assertEquals("Leary", surgery.surgeon().lastName());
        assertFalse(surgeries.existsById(1));
        assertTrue(surgeries.existsById(3));
        var checkup = orm().entity(Checkup.class).getById(1);
        assertEquals(1, checkup.vet().id());
    }

    @Test
    public void subtypeRepositoryWhereOnSubtypeMetamodel() {
        var vet = orm().entity(Vet.class).getById(3);
        var surgeries = capture(() -> orm().entity(Surgery.class).select()
                .where(Surgery_.surgeon, EQUALS, vet)
                .getResultList());
        assertTrue(statement().contains(".kind = ? AND ("), statement());
        assertEquals(1, surgeries.size());
        assertEquals(45, surgeries.getFirst().duration());
        var longOnes = orm().entity(Surgery.class).select()
                .where(Surgery_.duration, GREATER_THAN, 60)
                .getResultList();
        assertEquals(1, longOnes.size());
        var ofLeo = orm().entity(Surgery.class).select()
                .where(Surgery_.pet.name, EQUALS, "Leo")
                .getResultList();
        assertEquals(1, ofLeo.size());
        Metamodel<Surgery, String> surgeonName = Metamodel.of(Surgery.class, "surgeon.lastName");
        assertEquals(1, orm().entity(Surgery.class).select().where(surgeonName, EQUALS, "Leary").getResultList().size());
    }

    @Test
    public void subtypeRepositoryWithFilterJoinCarriesTheDiscriminator() {
        var surgeries = capture(() -> orm().entity(Surgery.class).select()
                .semiJoin(Pet.class).on(Surgery.class, it -> it.where(Pet_.name, EQUALS, "Basil"))
                .getResultList());
        assertTrue(statement().contains(".kind = ?"), statement());
        assertEquals(0, surgeries.size());
        var ofLeo = orm().entity(Surgery.class).select()
                .semiJoin(Pet.class).on(Surgery.class, it -> it.where(Pet_.name, EQUALS, "Leo"))
                .getResultList();
        assertEquals(1, ofLeo.size());
        var checkups = orm().entity(Checkup.class).select()
                .semiJoin(Pet.class).on(Checkup.class, it -> it.where(Pet_.name, EQUALS, "Leo"))
                .where(Checkup_.notes, EQUALS, "Healthy")
                .getResultList();
        assertEquals(1, checkups.size());
    }

    @Test
    public void filterJoinOnASubtypeCarriesTheDiscriminatorInItsSubquery() {
        // Surgeries treat pets 3 and 1, checkups pets 1 and 2; of 13 pets, the discriminator tells them apart.
        var withoutSurgery = capture(() -> orm().entity(Pet.class).select()
                .antiJoin(Surgery.class).on(Pet.class)
                .getResultList());
        assertTrue(statement().contains("NOT EXISTS ( SELECT 1 FROM treatment s WHERE s.kind = ? AND (s.pet_id = p.id) )"), statement());
        assertEquals(11, withoutSurgery.size());
        var withSurgery = orm().entity(Pet.class).select()
                .semiJoin(Surgery.class).on(Pet.class)
                .getResultList();
        assertEquals(2, withSurgery.size());
        var withoutLongSurgery = orm().entity(Pet.class).select()
                .antiJoin(Surgery.class).on(Pet.class, it -> it.where(Surgery_.duration, GREATER_THAN, 60))
                .getResultList();
        assertEquals(12, withoutLongSurgery.size());
        var withLongSurgery = orm().entity(Pet.class).select()
                .semiJoin(Surgery.class).on(Pet.class, it -> it.where(Surgery_.duration, GREATER_THAN, 60))
                .getResultList();
        assertEquals(List.of("Rosy"), withLongSurgery.stream().map(Pet::name).toList());
        var window = orm().entity(Pet.class).select()
                .antiJoin(Surgery.class).on(Pet.class)
                .narrow(Pet.class)
                .scroll(Scrollable.of(Pet_.id, 5));
        assertEquals(5, window.content().size());
        assertTrue(window.hasNext());
        var withoutCheckup = orm().entity(Pet.class).select()
                .antiJoin(Checkup.class).on(Pet.class)
                .getResultList();
        assertEquals(11, withoutCheckup.size());
    }

    // Single-Table: a subtype selected from the sealed type.

    @Test
    public void selectOfASubtypeReadsItsOwnRows() {
        var treatments = orm().entity(Treatment.class);
        var expected = orm().entity(Surgery.class).findAll();
        assertEquals(2, expected.size());
        var surgeries = treatments.select(Surgery.class);
        assertEquals(expected, capture(surgeries::getResultList));
        assertTrue(statement().endsWith("WHERE t.kind = ?"), statement());
        assertEquals(2, capture(surgeries::getResultCount));
        assertEquals("SELECT COUNT(*) FROM treatment t WHERE t.kind = ?", statement());
        assertEquals(2, surgeries.distinct().getResultCount());
        assertEquals(1, surgeries.limit(1).getResultCount());
        assertTrue(surgeries.exists());
        assertEquals(List.of(3, 4), treatments.selectRef(Surgery.class).getResultList().stream().map(Ref::id).toList());
        assertEquals(orm().entity(Checkup.class).findAll(), treatments.select(Checkup.class).getResultList());
        // The rows of every subtype are read without a condition.
        assertEquals(4, capture(() -> treatments.select().getResultList()).size());
        assertFalse(statement().contains("WHERE"), statement());
        assertEquals(4, treatments.count());
    }

    @Test
    public void selectOfASubtypeCombinesTheDiscriminatorWithAnyCondition() {
        var treatments = orm().entity(Treatment.class);
        var ofLeo = treatments.select(Surgery.class).where(Surgery_.pet.name, EQUALS, "Leo");
        assertEquals(List.of(45), capture(ofLeo::getResultList).stream().map(Surgery::duration).toList());
        assertTrue(statement().contains("WHERE t.kind = ? AND ("), statement());
        assertEquals(1, ofLeo.getResultCount());
        var either = treatments.select(Surgery.class)
                .where(it -> it.where(Surgery_.pet.name, EQUALS, "Leo").or(it.where(Surgery_.pet.name, EQUALS, "Basil")));
        assertEquals(1, either.getResultList().size());
        var withPet = treatments.select(Surgery.class)
                .semiJoin(Pet.class).on(Treatment.class, it -> it.where(Pet_.name, EQUALS, "Leo"));
        assertEquals(ofLeo.getResultList(), withPet.getResultList());
        assertFalse(treatments.select(Surgery.class).where(Surgery_.pet.name, EQUALS, "Basil").exists());
    }

    @Test
    public void selectOfASubtypeAmongOtherColumnsReadsItsOwnRows() {
        record SurgeryAndDay(Surgery surgery, LocalDate day) {}
        var treatments = orm().entity(Treatment.class);
        var rows = treatments.select(SurgeryAndDay.class, raw("\0, \0.treatment_date", Surgery.class, Treatment.class));
        assertEquals(orm().entity(Surgery.class).findAll(), rows.getResultList().stream().map(SurgeryAndDay::surgery).toList());
        assertEquals(List.of(LocalDate.of(2024, 3, 12), LocalDate.of(2024, 4, 13)),
                rows.getResultList().stream().map(SurgeryAndDay::day).toList());
    }

    @Test
    public void joinOntoASubtypeOfTheTableIsAnotherOccurrence() {
        var surgeries = orm().entity(Treatment.class).select(Surgery.class);
        var samePet = raw("\0.pet_id = \0.pet_id AND \0.duration > 60", Surgery.class, Treatment.class, Surgery.class);
        // The rows are the query's own, of which the join matches one. A left join keeps the other.
        var matched = surgeries.innerJoin(Surgery.class).on(samePet);
        assertEquals(List.of(3), matched.getResultList().stream().map(Surgery::id).toList());
        assertEquals(1, matched.getResultCount());
        var all = surgeries.leftJoin(Surgery.class).on(samePet);
        assertEquals(List.of(3, 4), all.getResultList().stream().map(Surgery::id).sorted().toList());
        assertEquals(2, all.getResultCount());
    }

    @Test
    public void selectOfTwoSubtypesIsRefused() {
        record Both(Surgery surgery, Checkup checkup) {}
        var both = orm().entity(Treatment.class).select(Both.class, raw("\0, \0", Surgery.class, Checkup.class));
        var exception = assertThrows(PersistenceException.class, both::getResultList);
        assertTrue(exception.getMessage().contains(
                "Cannot select both Surgery and Checkup: a row of Treatment is one of them."), exception.getMessage());
    }

    @Test
    public void templateThatSelectsASubtypeWithoutAWhereElementIsRefused() {
        var orm = orm();
        var exception = assertThrows(PersistenceException.class, () -> orm.query(raw("SELECT \0 FROM \0", Surgery.class, Templates.from(Treatment.class, true)))
                .getResultList(Surgery.class));
        assertTrue(exception.getMessage().contains("subtype of the single-table hierarchy Treatment"), exception.getMessage());
        var surgeries = orm.query(raw("SELECT \0 FROM \0 WHERE \0", Surgery.class, Templates.from(Treatment.class, true),
                Templates.where(Surgery_.duration, GREATER_THAN, 60))).getResultList(Surgery.class);
        assertEquals(List.of(3), surgeries.stream().map(Surgery::id).toList());
    }

    @Test
    public void templateThatSelectsASubtypeOfATableNamedAsTextIsRefused() {
        var orm = orm();
        // Pet and animal rows share their ids, which makes a relation between tables that hold no key to each other.
        for (var cats : List.of(
                raw("SELECT \0 FROM \0 INNER JOIN \0 ON a.id = p.id", Templates.select(Cat.class), Templates.from(Pet.class, "p", false), Templates.table(Animal.class, "a")),
                raw("SELECT \0 FROM \0 INNER JOIN \0 ON a.id = p.id", Templates.select(Cat.class), Templates.from(Pet.class, "p", false), Templates.table(Cat.class, "a")),
                raw("SELECT \0 FROM \0", Templates.select(Cat.class), Templates.table(Animal.class, "a")),
                raw("SELECT \0 FROM \0", Templates.select(Cat.class), Templates.table(Cat.class, "a")))) {
            var exception = assertThrows(PersistenceException.class, () -> capture(() -> orm.query(cats).getResultList(Cat.class)));
            assertTrue(exception.getMessage().contains("A statement that selects Cat, a subtype of the single-table hierarchy Animal, selects its rows by the discriminator"),
                    exception.getMessage());
            assertEquals(List.of(), statements);
        }
        // A table named as text supplies the rows of a type that is no subtype.
        var types = orm.query(raw("SELECT \0 FROM \0 INNER JOIN \0 ON pt.id = p.type_id", Templates.select(PetType.class),
                Templates.from(Pet.class, "p", false), Templates.table(PetType.class, "pt"))).getResultList(PetType.class);
        assertEquals(orm.entity(Pet.class).count(), types.size());
        // The join of the query builder carries the discriminator, as the where element of a statement on the hierarchy does.
        var joined = orm.entity(Pet.class).select(Cat.class).innerJoin(Animal.class).on(raw("\0 = \0", Animal_.id, Pet_.id));
        assertEquals(List.of("Luna", "Whiskers"), joined.getResultList().stream().map(Cat::name).sorted().toList());
        var ofHierarchy = orm.query(raw("SELECT \0 FROM \0 INNER JOIN pet p ON p.id = \0 WHERE \0", Templates.select(Cat.class),
                Templates.from(Animal.class, "a", false), Animal_.id, Templates.where(Cat_.indoor, EQUALS, true))).getResultList(Cat.class);
        assertEquals(List.of("Whiskers"), ofHierarchy.stream().map(Cat::name).toList());
    }

    @Test
    public void subtypeRepositoryInsertWritesTheDiscriminator() {
        var surgeries = orm().entity(Surgery.class);
        var pet = orm().entity(Pet.class).getById(2);
        var vet = orm().entity(Vet.class).getById(1);
        statements.clear();
        var id = observe(sql -> statements.add(sql.statement()),
                () -> surgeries.insertAndFetchId(new Surgery(null, pet, LocalDate.of(2024, 8, 1), vet, 15, null)));
        assertTrue(statement().startsWith("INSERT INTO treatment (kind, "), statement());
        assertEquals(3, surgeries.count());
        var inserted = assertInstanceOf(Surgery.class, orm().entity(Treatment.class).getById(id));
        assertEquals("Carter", inserted.surgeon().lastName());
        surgeries.insert(new Surgery(null, pet, LocalDate.of(2024, 8, 2), vet, 16, null));
        assertEquals(4, surgeries.count());
        assertEquals(2, orm().entity(Checkup.class).count());
    }

    @Test
    public void subtypeRepositoryBatchInsertWritesTheDiscriminator() {
        var checkups = orm().entity(Checkup.class);
        var pet = orm().entity(Pet.class).getById(3);
        checkups.insert(List.of(
                new Checkup(null, pet, LocalDate.of(2024, 9, 1), Ref.of(Vet.class, 2), "One"),
                new Checkup(null, pet, LocalDate.of(2024, 9, 2), null, "Two")));
        assertEquals(4, checkups.count());
        var ids = checkups.insertAndFetchIds(List.of(new Checkup(null, pet, LocalDate.of(2024, 9, 3), null, "Three")));
        assertEquals(1, ids.size());
        assertEquals("Three", checkups.getById(ids.getFirst()).notes());
        assertEquals(2, orm().entity(Surgery.class).count());
    }


    @Test
    public void subtypeRepositoryUpdateAndRemove() {
        var surgeries = orm().entity(Surgery.class);
        var surgery = surgeries.getById(3);
        surgeries.update(new Surgery(3, surgery.pet(), surgery.treatmentDate(), surgery.surgeon(), 100, null));
        assertEquals(100, surgeries.getById(3).duration());
        surgeries.remove(surgeries.getById(3));
        assertEquals(1, surgeries.count());
        surgeries.removeById(4);
        assertEquals(0, surgeries.count());
        assertEquals(2, orm().entity(Checkup.class).count(), "The checkups stay.");
    }

    @Test
    public void subtypeRepositoryRemoveAllKeepsTheOtherSubtypes() {
        var checkups = orm().entity(Checkup.class);
        checkups.removeAll();
        assertEquals(0, checkups.count());
        assertEquals(2, orm().entity(Surgery.class).count());
        assertEquals(2, orm().entity(Treatment.class).count());
    }

    @Test
    public void subtypeRepositoryDeleteAndUpdateBuilders() {
        var surgeries = orm().entity(Surgery.class);
        int updated = surgeries.update()
                .set(Surgery_.duration, 10)
                .where(Surgery_.duration, GREATER_THAN, 60)
                .executeUpdate();
        assertEquals(1, updated);
        assertEquals(10, surgeries.getById(3).duration());
        int deleted = capture(() -> surgeries.delete().where(Surgery_.duration, EQUALS, 10).executeUpdate());
        assertTrue(statement().contains(".kind = ?"), statement());
        assertEquals(1, deleted);
        assertEquals(1, surgeries.count());
        assertEquals(2, orm().entity(Checkup.class).count());
        assertEquals(1, surgeries.delete().unsafe().executeUpdate());
        assertEquals(2, orm().entity(Treatment.class).count());
    }

    @Test
    public void joinOntoSubtypeMatchesItsRowsOnly() {
        var pets = capture(() -> orm().entity(Pet.class).select()
                .innerJoin(Surgery.class).on(Pet.class)
                .getResultList());
        assertTrue(statement().contains("INNER JOIN treatment s ON s.pet_id = p.id AND s.kind = 'Surgery'"), statement());
        assertEquals(List.of("Leo", "Rosy"), pets.stream().map(Pet::name).sorted().toList());
        var checkedUp = orm().entity(Pet.class).select()
                .innerJoin(Checkup.class).on(Pet.class)
                .getResultList();
        assertEquals(List.of("Basil", "Leo"), checkedUp.stream().map(Pet::name).sorted().toList());
    }

    @Test
    public void rawStatementOnSubtypeCarriesTheDiscriminatorInItsWhereClause() {
        var surgeries = orm().query(raw("SELECT \0 FROM \0 WHERE \0", Surgery.class, Surgery.class,
                        Templates.where(Surgery_.duration, GREATER_THAN, 60)))
                .getResultList(Surgery.class);
        assertEquals(1, surgeries.size());
        assertEquals(90, surgeries.getFirst().duration());
        // A condition written out carries no where element to hold the discriminator.
        var exception = assertThrows(PersistenceException.class,
                () -> orm().query(raw("SELECT \0 FROM \0 WHERE \0 > \0", Surgery.class, Surgery.class, Surgery_.duration, 60))
                        .getResultList(Surgery.class));
        assertTrue(exception.getMessage().contains("where element"), exception.getMessage());
    }

    @Test
    public void rawStatementOnSubtypeWithoutWhereClauseIsRefused() {
        var exception = assertThrows(PersistenceException.class,
                () -> orm().query(raw("SELECT \0 FROM \0", Surgery.class, Surgery.class)).getResultList(Surgery.class));
        assertTrue(exception.getMessage().contains("WHERE"), exception.getMessage());
        var delete = assertThrows(PersistenceException.class,
                () -> orm().query(raw("DELETE FROM \0", Surgery.class)).unsafe().executeUpdate());
        assertTrue(delete.getMessage().contains("WHERE"), delete.getMessage());
        assertEquals(4, orm().entity(Treatment.class).count());
    }

    @Test
    public void subtypeRepositoryValidatesTheHierarchy() {
        var model = orm().model(Surgery.class);
        assertEquals("treatment", model.name());
        assertEquals(Surgery.class, model.type());
        assertFalse(model.declaredColumns().stream().map(Column::name).anyMatch("kind"::equals),
                "The discriminator is not a column of the subtype's record.");
    }

    @Test
    public void schemaValidationChecksTheHierarchyTable() {
        assertEquals(List.of(), orm().validateSchema(List.of(Treatment.class)));
        assertEquals(List.of(), orm().validateSchema(List.of(Surgery.class, Checkup.class)));
        assertEquals(List.of(), orm().validateSchema(List.of(Surgery.class)));
        assertEquals(List.of(), orm().validateSchema(List.of(JoinedTreatment.class, JoinedCheckup.class, JoinedSurgery.class)));
        // A hierarchy with no table of its own reports it once, through the sealed type, however many of its types
        // are listed.
        var missing = orm().validateSchema(List.of(MissingKind.class, MissingHierarchy.class, OtherMissingKind.class));
        assertEquals(1, missing.size(), missing.toString());
        assertTrue(missing.getFirst().contains("MissingHierarchy"), missing.getFirst());
    }

    @Test
    public void typeIndexListsTheSealedTypes() {
        var types = TypeDiscovery.getDataTypes();
        assertTrue(types.contains(Treatment.class), "the sealed entity");
        assertTrue(types.contains(JoinedTreatment.class), "the joined sealed entity");
        assertTrue(types.contains(Surgery.class), "its subtypes");
    }

    @Discriminator
    sealed interface MissingHierarchy extends Entity<Integer> permits MissingKind, OtherMissingKind {
        @Override
        Integer id();
    }

    record MissingKind(@PK Integer id) implements MissingHierarchy {}

    record OtherMissingKind(@PK Integer id, String note) implements MissingHierarchy {}

    @Test
    public void convertedFieldOfASubtypeGoesThroughItsConverter() {
        var treatments = orm().entity(Treatment.class);
        var surgery = assertInstanceOf(Surgery.class, treatments.findById(3).orElseThrow());
        assertEquals(new Outcome("recovered"), surgery.outcome());
        var surgeries = orm().entity(Surgery.class);
        var id = surgeries.insertAndFetchId(new Surgery(null, surgery.pet(), LocalDate.of(2024, 9, 1), surgery.surgeon(), 25, new Outcome("stable")));
        assertEquals(new Outcome("stable"), surgeries.findById(id).orElseThrow().outcome());
        var ids = treatments.insertAndFetchIds(List.of(
                new Surgery(null, surgery.pet(), LocalDate.of(2024, 9, 2), surgery.surgeon(), 35, new Outcome("observed")),
                new Checkup(null, surgery.pet(), LocalDate.of(2024, 9, 3), null, "Fine")));
        assertEquals(new Outcome("observed"), assertInstanceOf(Surgery.class, treatments.findById(ids.getFirst()).orElseThrow()).outcome());
        treatments.update(new Surgery(id, surgery.pet(), LocalDate.of(2024, 9, 1), surgery.surgeon(), 25, null));
        assertNull(surgeries.findById(id).orElseThrow().outcome());
        var byTreatment = treatments.select().where(Treatment_.id, EQUALS, ids.getFirst()).getResultList();
        assertEquals(new Outcome("observed"), assertInstanceOf(Surgery.class, byTreatment.getFirst()).outcome());
        // A value the field is compared with, or set to, goes through the converter as well.
        var observed = treatments.select().where(Surgery_.outcome, EQUALS, new Outcome("observed")).getResultList();
        assertEquals(List.of(ids.getFirst()), observed.stream().map(Treatment::id).toList());
        assertEquals(1, surgeries.select().where(Surgery_.outcome, IN, List.of(new Outcome("observed"), new Outcome("none"))).getResultList().size());
        var recovered = orm().entity(Pet.class).select()
                .semiJoin(Surgery.class).on(Pet.class, it -> it.where(Surgery_.outcome, EQUALS, new Outcome("recovered")))
                .getResultList();
        assertEquals(List.of("Rosy"), recovered.stream().map(Pet::name).toList());
        assertEquals(1, surgeries.update().set(Surgery_.outcome, new Outcome("healed")).where(Surgery_.id, EQUALS, id).executeUpdate());
        assertEquals(new Outcome("healed"), surgeries.findById(id).orElseThrow().outcome());
    }

    @Test
    public void queryColumnOfTheSubtypesIsOneColumnOfTheSharedTable() {
        assertEquals(List.of("keywords"), orm().model(Treatment.class).queryColumns().stream().map(Column::name).toList());
        var checkups = capture(() -> orm().entity(Checkup.class).select()
                .where(Checkup_.keywords, EQUALS, "healthy")
                .getResultList());
        assertEquals("Healthy", checkups.getFirst().notes());
        assertFalse(statement().contains("keywords,"), "never selected: " + statement());
        var surgeries = orm().entity(Treatment.class).select().where(Surgery_.keywords, EQUALS, "spay").getResultList();
        assertEquals(90, assertInstanceOf(Surgery.class, surgeries.getFirst()).duration());
        var checkedUp = orm().entity(Treatment.class).select().where(Checkup_.keywords, EQUALS, "healthy").getResultList();
        assertEquals(1, checkedUp.size());
    }

    @Test
    public void subtypeOfAnInvalidHierarchyIsRefused() {
        var exception = assertThrows(PersistenceException.class, () -> orm().entity(BrokenKind.class).model());
        var messages = new ArrayList<String>();
        for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
            messages.add(String.valueOf(cause.getMessage()));
        }
        assertTrue(messages.stream().anyMatch(message -> message.contains("generation strategy")), messages.toString());
    }

    @Discriminator
    // Private, so validation at startup leaves it to this test.
    private sealed interface BrokenHierarchy extends Entity<Integer> permits BrokenKind, OtherBrokenKind {
        @Override
        Integer id();
    }

    private record BrokenKind(@PK Integer id) implements BrokenHierarchy {}

    @Test
    public void whereOnSealedMetamodelBeyondRefJoinsTheReferencedTable() {
        var ofCats = capture(() -> orm().entity(Treatment.class).select()
                .where(Treatment_.pet.type.name, EQUALS, "cat")
                .getResultList());
        assertTrue(statement().contains("JOIN pet_type"), statement());
        assertEquals(2, ofCats.size());
        assertTrue(ofCats.stream().allMatch(it -> it.pet().name().equals("Leo")));
        Metamodel<Treatment, String> typeName = Metamodel.of(Treatment.class, "pet.type.name");
        assertEquals(1, orm().entity(Treatment.class).select().where(typeName, EQUALS, "dog").getResultList().size());
    }

    @Test
    public void whereOnSubtypeMetamodelBeyondRefJoinsTheReferencedTable() {
        var byVet = capture(() -> orm().entity(Treatment.class).select()
                .where(Checkup_.vet.lastName, EQUALS, "Carter")
                .getResultList());
        assertTrue(statement().contains("JOIN vet"), statement());
        assertEquals(1, byVet.size());
        assertEquals("Healthy", assertInstanceOf(Checkup.class, byVet.getFirst()).notes());
        var checkups = orm().entity(Checkup.class).select()
                .where(Checkup_.vet.lastName, EQUALS, "Carter")
                .getResultList();
        assertEquals(1, checkups.size());
        assertEquals(1, orm().entity(Surgery.class).select()
                .where(Surgery_.pet.type.name, EQUALS, "dog")
                .getResultList().size());
    }

    @Test
    public void whereOnJoinedMetamodelBeyondRefJoinsTheReferencedTable() {
        var ofDogs = orm().entity(JoinedTreatment.class).select()
                .where(JoinedTreatment_.pet.type.name, EQUALS, "dog")
                .getResultList();
        assertEquals(1, ofDogs.size());
        assertInstanceOf(JoinedSurgery.class, ofDogs.getFirst());
    }

    private record OtherBrokenKind(@PK(generation = NONE) Integer id) implements BrokenHierarchy {}

    // Joined Table.

    @Test
    public void selectJoinedTypeJoinsBaseAndExtensionForeignKeys() {
        var treatments = capture(() -> orm().entity(JoinedTreatment.class).select().getResultList());
        String sql = statement();
        assertTrue(sql.contains("INNER JOIN pet"), sql);
        assertTrue(sql.contains("LEFT JOIN joined_surgery"), sql);
        assertTrue(sql.contains("LEFT JOIN vet"), sql);
        assertTrue(sql.contains(".pet_id"), sql);
        assertEquals(2, treatments.size());
        var checkup = assertInstanceOf(JoinedCheckup.class, treatments.get(0));
        assertEquals("Leo", checkup.pet().name());
        assertEquals("Healthy", checkup.notes());
        var surgery = assertInstanceOf(JoinedSurgery.class, treatments.get(1));
        assertEquals("Rosy", surgery.pet().name());
        assertEquals("Leary", surgery.surgeon().lastName());
    }

    @Test
    public void insertAndUpdateJoinedTypeWriteForeignKeys() {
        var treatments = orm().entity(JoinedTreatment.class);
        var pet = orm().entity(Pet.class).getById(2);
        var vet = orm().entity(Vet.class).getById(4);
        var id = treatments.insertAndFetchId(new JoinedSurgery(null, pet, vet));
        var surgery = assertInstanceOf(JoinedSurgery.class, treatments.getById(id));
        assertEquals("Basil", surgery.pet().name());
        assertEquals("Ortega", surgery.surgeon().lastName());
        var otherVet = orm().entity(Vet.class).getById(5);
        treatments.update(new JoinedSurgery(id, orm().entity(Pet.class).getById(1), otherVet));
        var updated = assertInstanceOf(JoinedSurgery.class, treatments.getById(id));
        assertEquals("Leo", updated.pet().name());
        assertEquals("Stevens", updated.surgeon().lastName());
        var checkupId = treatments.insertAndFetchId(new JoinedCheckup(null, pet, "New"));
        assertEquals("Basil", assertInstanceOf(JoinedCheckup.class, treatments.getById(checkupId)).pet().name());
        assertEquals(4, treatments.count());
    }

    @Test
    public void whereOnJoinedMetamodels() {
        var pet = orm().entity(Pet.class).getById(3);
        var ofRosy = orm().entity(JoinedTreatment.class).select()
                .where(JoinedTreatment_.pet, EQUALS, pet)
                .getResultList();
        assertEquals(1, ofRosy.size());
        var vet = orm().entity(Vet.class).getById(2);
        var ofLeary = capture(() -> orm().entity(JoinedTreatment.class).select()
                .where(JoinedSurgery_.surgeon, EQUALS, vet)
                .getResultList());
        assertTrue(statement().contains("surgeon_id = ?"), statement());
        assertEquals(1, ofLeary.size());
        assertInstanceOf(JoinedSurgery.class, ofLeary.getFirst());
        var byName = orm().entity(JoinedTreatment.class).select()
                .where(JoinedSurgery_.surgeon.lastName, EQUALS, "Leary")
                .getResultList();
        assertEquals(1, byName.size());
        var byOwner = orm().entity(JoinedTreatment.class).select()
                .where(Metamodel.of(JoinedTreatment.class, "pet.owner.lastName"), EQUALS, "Davis")
                .getResultList();
        assertEquals(1, byOwner.size());
    }

    @Test
    public void joinedSubtypeAsEntityIsRefused() {
        var repository = assertThrows(PersistenceException.class, () -> orm().entity(JoinedSurgery.class));
        assertTrue(repository.getMessage().contains("joined inheritance"), repository.getMessage());
        var select = assertThrows(PersistenceException.class,
                () -> orm().selectFrom(JoinedSurgery.class).getResultList());
        assertTrue(select.getMessage().contains("joined inheritance"), select.getMessage());
    }
}
