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

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static st.orm.GenerationStrategy.NONE;
import static st.orm.core.template.SqlInterceptor.observe;

import java.nio.ByteBuffer;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import st.orm.Convert;
import st.orm.Converter;
import st.orm.Data;
import st.orm.DbColumn;
import st.orm.DbTable;
import st.orm.Entity;
import st.orm.FK;
import st.orm.Json;
import st.orm.Metamodel;
import st.orm.PK;
import st.orm.Persist;
import st.orm.PersistenceException;
import st.orm.Projected;
import st.orm.Projection;
import st.orm.ProjectionOf;
import st.orm.ProjectionQuery;
import st.orm.QueryColumn;
import st.orm.Ref;
import st.orm.UK;
import st.orm.core.model.Address;
import st.orm.core.model.City;
import st.orm.core.model.Owner;
import st.orm.core.model.Pet;
import st.orm.core.model.PetExtension;
import st.orm.core.model.PetPair;
import st.orm.core.model.PetType;
import st.orm.core.model.Visit;
import st.orm.core.model.VisitWithCompoundFK;
import st.orm.core.model.polymorphic.Animal;
import st.orm.core.model.polymorphic.Cat;
import st.orm.core.model.polymorphic.Dog;
import st.orm.core.model.polymorphic.JoinedAnimal;
import st.orm.core.model.polymorphic.JoinedCat;
import st.orm.core.template.Column;
import st.orm.core.template.ORMTemplate;

/**
 * A projection that cannot be read is refused before a statement runs, with the path of the component that is wrong.
 * The database behind these tests has no tables, so a statement would fail as well, with another message.
 *
 * <p>The projections are private, which keeps the annotation processor from refusing them first.</p>
 */
public class ProjectionMappingIntegrationTest {

    @ProjectionOf(Pet.class)
    private record PetName(@PK Integer id, String name) implements Projection<Integer> {}

    private final ORMTemplate orm;

    ProjectionMappingIntegrationTest() {
        this.orm = ORMTemplate.of(new DriverManagerDataSource("jdbc:h2:mem:projection_mapping"));
    }

    private void assertRefused(Class<? extends Data> type, String... expected) {
        var statements = new ArrayList<String>();
        var exception = observe(sql -> statements.add(sql.statement()), () -> assertThrows(RuntimeException.class,
                () -> orm.selectFrom(type).getResultList()));
        var message = new StringBuilder();
        for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
            message.append(cause.getMessage()).append(System.lineSeparator());
        }
        for (var text : expected) {
            assertTrue(message.toString().contains(text), () -> "Expected '" + text + "' in: " + message);
        }
        assertEquals(List.of(), statements);
    }

    /** Asserts the whole message that a type is refused with. */
    private void assertMessage(Class<? extends Data> type, String expected) {
        Throwable cause = assertThrows(RuntimeException.class, () -> orm.selectFrom(type).getResultList());
        while (cause.getCause() != null) {
            cause = cause.getCause();
        }
        assertEquals(expected, cause.getMessage());
    }

    @ProjectionOf(Owner.class)
    private record NoProjection(Integer id) {}

    @ProjectionOf(Owner.class)
    private record OfEntity(@PK Integer id) implements Entity<Integer> {}

    @ProjectionOf(Owner.class)
    private record NoProjectionList(@PK Integer id, List<NoProjectionPet> pets) implements Data {}

    @ProjectionOf(Pet.class)
    private record NoProjectionPet(String name) {}

    @ProjectionOf(Owner.class)
    @DbTable("owner")
    private record WithTable(@PK Integer id) implements Projection<Integer> {}

    @ProjectionOf(Owner.class)
    @ProjectionQuery("SELECT * FROM owner")
    private record WithQuery(@PK Integer id) implements Projection<Integer> {}

    @ProjectionOf(Cat.class)
    private record OfSubtype(@PK Integer id) implements Projection<Integer> {}

    @ProjectionOf(Animal.class)
    private record OfSealed(@PK Integer id) implements Projection<Integer> {}

    @Test
    void annotationIsRefusedWhereItNamesNoTable() {
        String message = "@ProjectionOf must only be used on types that implement Projection or Data, and not on an entity: ";
        var query = orm.query("SELECT id FROM owner");
        assertEquals(message + "NoProjection.",
                assertThrows(PersistenceException.class, () -> query.getResultList(NoProjection.class)).getMessage());
        assertRefused(OfEntity.class, message + "OfEntity.");
        var exception = assertThrows(PersistenceException.class, () -> orm.model(OfEntity.class));
        assertTrue(exception.getMessage().contains(message + "OfEntity."), exception.getMessage());
        assertRefused(NoProjectionList.class, message + "NoProjectionPet.");
        assertRefused(WithTable.class, "WithTable reads the rows of Owner", "@DbTable");
        assertRefused(WithQuery.class, "WithQuery reads the rows of Owner", "@ProjectionQuery");
        assertRefused(OfSubtype.class, "OfSubtype cannot be a projection of Cat");
        assertRefused(OfSealed.class, "OfSealed cannot be a projection of Animal");
    }

    private interface Shape extends Data {}

    @ProjectionOf(Shape.class)
    private record OfInterface(@PK Integer id) implements Projection<Integer> {}

    @ProjectionOf(PetName.class)
    private record OfProjection(String name) implements Data {}

    @ProjectionQuery("")
    private record EmptyQuery(@PK Integer id) implements Projection<Integer> {}

    @ProjectionOf(EmptyQuery.class)
    private record OfEmptyQuery(@PK Integer id) implements Projection<Integer> {}

    @ProjectionQuery("SELECT id FROM owner")
    private record DataQuery(@PK Integer id) implements Data {}

    @ProjectionOf(DataQuery.class)
    private record OfDataQuery(@PK Integer id) implements Projection<Integer> {}

    @Test
    void sourceThatHasNoRowsOfItsOwnIsRefused() {
        assertRefused(OfInterface.class, "OfInterface cannot be a projection of Shape. @ProjectionOf names a record or data class that maps a table or a query by itself");
        assertRefused(OfProjection.class, "OfProjection cannot be a projection of PetName, which is a projection of Pet itself. Use @ProjectionOf(Pet).");
        assertRefused(OfEmptyQuery.class, "ProjectionQuery must specify a query: EmptyQuery");
        assertRefused(OfDataQuery.class, "ProjectionQuery must only be used on records implementing Projection: DataQuery");
    }

    /** A source that identifies its rows by no component. */
    private record Reading(@FK Ref<Owner> owner, double temperature) implements Data {}

    @ProjectionOf(Reading.class)
    private record ReadingView(double temperature) implements Data {}

    @ProjectionOf(Reading.class)
    private record ReadingWithKey(@PK double temperature) implements Data {}

    @ProjectionOf(Reading.class)
    private record ReadingWithList(double temperature, List<PetName> pets) implements Data {}

    @ProjectionOf(Owner.class)
    private record OwnerWithReadings(@PK Integer id, List<ReadingView> readings) implements Data {}

    @Test
    void sourceWithoutAPrimaryKeyHasNoPartInAList() {
        assertEquals(1, orm.model(ReadingView.class).columns().size());
        assertRefused(ReadingWithKey.class, "ReadingWithKey.temperature is marked as @PK, but Reading has no primary key. Remove @PK.");
        assertRefused(ReadingWithList.class, "ReadingWithList declares the list ReadingWithList.pets, so it must map its primary key");
        assertRefused(OwnerWithReadings.class, "OwnerWithReadings.readings cannot be read: Reading has no primary key, which orders the elements of a list.");
    }

    @ProjectionOf(Owner.class)
    private record Misspelled(@PK Integer id, String fristName) implements Projection<Integer> {}

    @ProjectionOf(Owner.class)
    private record OwnColumn(@PK Integer id, @DbColumn("nick") String nickname) implements Projection<Integer> {}

    @ProjectionOf(Owner.class)
    private record OwnListColumn(@PK Integer id, @Convert(converter = PetNames.class) List<PetName> pets)
            implements Projection<Integer> {}

    @Test
    void componentThatTheSourceDoesNotHaveIsRefused() {
        assertRefused(Misspelled.class, "Misspelled.fristName is not a component of Owner. Use the name of a component of Owner, name the path it reads with @Projected, or map the column on Owner.");
        assertRefused(OwnColumn.class, "OwnColumn.nickname is not a component of Owner.");
        assertRefused(OwnListColumn.class, "OwnListColumn.pets is not a component of Owner.");
    }

    @ProjectionOf(Owner.class)
    private record OtherKey(@PK Integer ownerId) implements Projection<Integer> {}

    @ProjectionOf(Owner.class)
    private record KeyOfOtherComponent(@PK String firstName) implements Projection<String> {}

    @ProjectionOf(Owner.class)
    private record OtherKeyType(@PK Long id) implements Projection<Long> {}

    @ProjectionOf(Owner.class)
    private record OtherIdType(String firstName) implements Projection<String> {}

    @ProjectionOf(Owner.class)
    private record OtherColumn(@PK Integer id, @DbColumn("nick") String firstName) implements Projection<Integer> {}

    @ProjectionOf(Owner.class)
    private record OtherValueType(@PK Integer id, Integer firstName) implements Projection<Integer> {}
    @ProjectionOf(Owner.class)
    private record OtherInlineType(@PK Integer id, Street address) implements Projection<Integer> {}

    private record Street(String address) {}

    @ProjectionOf(Owner.class)
    private record InlineOverAColumn(@PK Integer id, Street firstName) implements Projection<Integer> {}

    @ProjectionOf(Owner.class)
    private record UnmarkedKeyType(Long id) implements Projection<Integer> {}

    @ProjectionOf(Owner.class)
    private record UnmarkedKeyColumn(@DbColumn("owner_key") Integer id) implements Projection<Integer> {}

    @ProjectionOf(Owner.class)
    private record UnmarkedKeyOfVoid(Integer id) implements Projection<Void> {}

    @Test
    void componentThatDoesNotFitTheEntityIsRefused() {
        assertRefused(UnmarkedKeyType.class, "UnmarkedKeyType.id has type Long, but the primary key Owner.id has type Integer.");
        assertRefused(UnmarkedKeyColumn.class, "UnmarkedKeyColumn.id takes its column from Owner.id. Remove the column name.");
        assertRefused(UnmarkedKeyOfVoid.class, "Projection UnmarkedKeyOfVoid declares Projection<Void> but has a primary key: id.");
        assertRefused(OtherKey.class, "OtherKey.ownerId is not the primary key of Owner. Name the component 'id', as Owner does.");
        assertRefused(KeyOfOtherComponent.class, "KeyOfOtherComponent.firstName is not the primary key of Owner");
        assertRefused(OtherKeyType.class, "OtherKeyType.id has type Long, but the primary key Owner.id has type Integer.");
        assertRefused(OtherIdType.class, "Projection OtherIdType declares id type String, but the primary key Owner.id identifies rows by Integer.");
        assertRefused(OtherColumn.class, "OtherColumn.firstName takes its column from Owner.firstName. Remove the column name.");
        assertRefused(OtherValueType.class, "OtherValueType.firstName has type Integer, but Owner.firstName has type String. Use that type, or select a converter with @Convert.");
        assertRefused(OtherInlineType.class, "OtherInlineType.address has type Street, but Owner.address has type Address");
        assertRefused(InlineOverAColumn.class, "InlineOverAColumn.firstName has type Street, but Owner.firstName has type String. An inline record takes its columns from its own components");
    }

    @ProjectionOf(Pet.class)
    private record UnknownForeignKey(@PK Integer id, @FK Owner keeper) implements Projection<Integer> {}

    @ProjectionOf(Pet.class)
    private record ForeignKeyOnAColumn(@PK Integer id, @FK Ref<Owner> name) implements Projection<Integer> {}

    @ProjectionOf(Pet.class)
    private record OtherTarget(@PK Integer id, @FK City owner) implements Projection<Integer> {}

    @ProjectionOf(Pet.class)
    private record OtherTargetRef(@PK Integer id, @FK Ref<City> owner) implements Projection<Integer> {}

    @ProjectionOf(Pet.class)
    private record UnmarkedScalar(@PK Integer id, Integer owner) implements Projection<Integer> {}

    @ProjectionOf(Pet.class)
    private record ScalarForeignKey(@PK Integer id, @FK Integer owner) implements Projection<Integer> {}

    @ProjectionOf(Pet.class)
    private record UnmarkedTarget(Integer id, City owner) implements Projection<Integer> {}

    @ProjectionOf(Pet.class)
    private record UnmarkedRequired(Integer id, OwnerName owner) implements Projection<Integer> {}

    @ProjectionOf(Pet.class)
    private record RequiredForeignKey(@PK Integer id, @FK OwnerName owner) implements Projection<Integer> {}

    @ProjectionOf(Pet.class)
    private record RequiredRef(@PK Integer id, @FK Ref<Owner> owner) implements Projection<Integer> {}

    @ProjectionOf(Owner.class)
    private record OwnerName(@PK Integer id, String firstName) implements Projection<Integer> {}

    /** The rows without an owner would not be part of the result, or fail to be read. */
    @Test
    void foreignKeyThatIsNullableOnTheEntityIsNullableOnTheProjection() {
        assertRefused(RequiredForeignKey.class, "RequiredForeignKey.owner is not nullable, but the foreign key Pet.owner is. Declare it nullable.");
        assertRefused(RequiredRef.class, "RequiredRef.owner is not nullable, but the foreign key Pet.owner is. Declare it nullable.");
    }

    private record Checkup(@PK Integer id, @FK Ref<Animal> animal) implements Entity<Integer> {}
    private record CatCheckup(@PK Integer id, @FK Ref<Cat> animal) implements Entity<Integer> {}

    @ProjectionOf(Checkup.class)
    private record CheckupOfAnimal(Integer id, Ref<Animal> animal) implements Projection<Integer> {}
    @ProjectionOf(Checkup.class)
    private record CheckupOfCat(Integer id, Ref<Cat> animal) implements Projection<Integer> {}
    @ProjectionOf(Checkup.class)
    private record CheckupOfDog(Integer id, Ref<Dog> animal) implements Projection<Integer> {}
    @ProjectionOf(CatCheckup.class)
    private record CatCheckupOfAnimal(Integer id, Ref<Animal> animal) implements Projection<Integer> {}

    /** A foreign key to a sealed entity refers to a row of any of its subtypes, and not to one of them. */
    @Test
    void foreignKeyToASealedEntityKeepsItsTarget() {
        assertEquals(List.of("id", "animal_id"), orm.model(CheckupOfAnimal.class).columns().stream().map(Column::name).toList());
        assertRefused(CheckupOfCat.class, "CheckupOfCat.animal refers to Cat, but the foreign key Checkup.animal refers to Animal.");
        assertRefused(CheckupOfDog.class, "CheckupOfDog.animal refers to Dog, but the foreign key Checkup.animal refers to Animal.");
        assertRefused(CatCheckupOfAnimal.class, "CatCheckupOfAnimal.animal refers to Animal, but the foreign key CatCheckup.animal refers to Cat.");
    }

    @Test
    void foreignKeyThatDoesNotFitTheEntityIsRefused() {
        assertRefused(UnknownForeignKey.class, "UnknownForeignKey.keeper takes its column from the foreign key of the same name, and Pet declares no foreign key 'keeper'.");
        assertRefused(ForeignKeyOnAColumn.class, "Pet declares no foreign key 'name'.");
        assertRefused(OtherTarget.class, "OtherTarget.owner refers to City, but the foreign key Pet.owner refers to Owner.", "@ProjectionOf(Owner)");
        assertRefused(OtherTargetRef.class, "OtherTargetRef.owner refers to City");
        assertRefused(UnmarkedScalar.class, "UnmarkedScalar.owner has type Integer, but Pet.owner is a foreign key to Owner. Use Owner, Ref<Owner>, or a projection with @ProjectionOf(Owner).");
        assertRefused(ScalarForeignKey.class, "ScalarForeignKey.owner has type Integer, but Pet.owner is a foreign key to Owner.");
        assertRefused(UnmarkedTarget.class, "UnmarkedTarget.owner refers to City, but the foreign key Pet.owner refers to Owner.");
        assertRefused(UnmarkedRequired.class, "UnmarkedRequired.owner is not nullable, but the foreign key Pet.owner is. Declare it nullable.");
    }

    /** A projection that leaves out its primary key, which nothing in a list of it needs. */
    @ProjectionOf(Pet.class)
    private record PetWithoutKey(String name) implements Data {}

    @ProjectionOf(Visit.class)
    private record InlineWithoutKey(@PK Integer id, @FK PetWithoutKey pet) implements Projection<Integer> {}

    @ProjectionOf(Visit.class)
    private record RefWithoutKey(@PK Integer id, @FK Ref<PetWithoutKey> pet) implements Projection<Integer> {}

    /** An invalid projection two foreign keys away. */
    @ProjectionOf(Visit.class)
    private record InlineOfInvalid(@PK Integer id, @FK OtherTarget pet) implements Projection<Integer> {}

    private record ReferenceToInvalid(@PK Integer id, @FK Ref<InlineOfInvalid> visit) implements Entity<Integer> {}

    @Test
    void foreignKeyToATypeWithoutAPrimaryKeyIsRefused() {
        assertMessage(InlineWithoutKey.class, "InlineWithoutKey.pet is a foreign key to PetWithoutKey, which has no primary key. Declare the key of PetWithoutKey with @PK.");
        assertMessage(RefWithoutKey.class, "RefWithoutKey.pet is a foreign key to PetWithoutKey, which has no primary key. Declare the key of PetWithoutKey with @PK.");
    }

    /** The message names the component that is wrong, and not the foreign keys that lead to it. */
    @Test
    void problemOfAReferredTypeIsReportedAsItsOwn() {
        assertMessage(ReferenceToInvalid.class, "OtherTarget.owner refers to City, but the foreign key Pet.owner refers to Owner. Use Owner, or a projection with @ProjectionOf(Owner).");
    }

    @ProjectionOf(Owner.class)
    private record SealedList(@PK Integer id, List<JoinedAnimal> animals) implements Projection<Integer> {}

    @ProjectionOf(Owner.class)
    private record SubtypeList(@PK Integer id, List<JoinedCat> cats) implements Projection<Integer> {}

    @DbTable("pet")
    private record PlainPet(@PK Integer id) implements Projection<Integer> {}

    @ProjectionOf(Owner.class)
    private record PlainList(@PK Integer id, List<PlainPet> pets) implements Projection<Integer> {}

    @ProjectionOf(Owner.class)
    private record ColumnList(@PK Integer id, @DbColumn("pets") List<PetName> pets) implements Projection<Integer> {}

    @ProjectionOf(Owner.class)
    private record WithoutKey(String firstName, List<PetName> pets) implements Projection<Integer> {}

    @ProjectionOf(City.class)
    private record Unconnected(@PK Integer id, List<PetName> pets) implements Projection<Integer> {}

    @ProjectionOf(PetPair.class)
    private record TwoPets(@PK Integer id) implements Projection<Integer> {}

    @ProjectionOf(Pet.class)
    private record Ambiguous(@PK Integer id, List<TwoPets> visits) implements Projection<Integer> {}

    @ProjectionOf(Pet.class)
    private record AmbiguousEntity(Integer id, List<PetPair> pairs) implements Projection<Integer> {}

    @ProjectionOf(Owner.class)
    private record InvalidElement(@PK Integer id, List<OtherTarget> pets) implements Projection<Integer> {}

    @Test
    void listThatCannotBeReadIsRefused() {
        assertRefused(SealedList.class, "SealedList.animals is a list of JoinedAnimal.", "not a sealed entity or one of its subtypes");
        assertRefused(SubtypeList.class, "SubtypeList.cats is a list of JoinedCat.", "not a sealed entity or one of its subtypes");
        assertMessage(PlainList.class, "PlainList.pets cannot be read: PlainPet declares no foreign key to Owner, and no entity whose "
                + "primary key is a foreign key to each of them connects the two. Name the type that connects them with "
                + "@Projected(through = ...), or the path from PlainPet to Owner with @Projected(\"...\").");
        assertRefused(ColumnList.class, "ColumnList.pets is a list of PetName", "Remove @DbColumn");
        assertRefused(WithoutKey.class, "WithoutKey declares the list WithoutKey.pets, so it must map its primary key");
        assertRefused(Unconnected.class, "Unconnected.pets cannot be read: Pet declares no foreign key to City, and no entity");
        assertMessage(Ambiguous.class, "Ambiguous.visits is ambiguous: PetPair refers to Pet by more than one foreign key: PetPair.first, "
                + "PetPair.second. Name the one to follow: @Projected(\"first\").");
        assertRefused(AmbiguousEntity.class, "AmbiguousEntity.pairs is ambiguous", "@Projected(\"first\").");
        assertRefused(InvalidElement.class, "OtherTarget.owner refers to City");
    }

    @ProjectionOf(Owner.class)
    private record CyclicOwner(@PK Integer id, List<CyclicPet> pets) implements Projection<Integer> {}

    @ProjectionOf(Pet.class)
    private record CyclicPet(@PK Integer id, @Nullable @FK CyclicOwner owner) implements Projection<Integer> {}

    @ProjectionOf(Owner.class)
    private record OwnerWithPets(@PK Integer id, List<PetName> pets) implements Projection<Integer> {}

    @ProjectionOf(Pet.class)
    private record PetWithOwner(@PK Integer id, @Nullable @FK OwnerWithPets owner) implements Projection<Integer> {}

    private record Node(@PK Integer id, @Nullable @FK Ref<Node> parent) implements Entity<Integer> {}

    @ProjectionOf(Node.class)
    private record NodeView(@PK Integer id, List<NodeView> children) implements Projection<Integer> {}

    @ProjectionOf(PetType.class)
    private record ThroughOnColumn(@PK Integer id, @Projected(through = Pet.class) String name) implements Projection<Integer> {}

    @ProjectionOf(PetType.class)
    private record ThroughProjection(@PK Integer id, @Projected(through = PetName.class) List<Owner> owners) implements Projection<Integer> {}

    @ProjectionOf(PetType.class)
    private record ThroughSubtype(@PK Integer id, @Projected(through = JoinedCat.class) List<Owner> owners) implements Projection<Integer> {}

    private record Keyless(@FK PetType type, @FK Owner owner) implements Data {}

    @ProjectionOf(PetType.class)
    private record ThroughKeyless(@PK Integer id, @Projected(through = Keyless.class) List<Owner> owners) implements Projection<Integer> {}

    @ProjectionQuery("SELECT id, type_id, owner_id FROM pet")
    private record PetLink(@PK Integer id, @FK PetType type, @FK Owner owner) implements Projection<Integer> {}

    @ProjectionOf(PetType.class)
    private record ThroughQuery(@PK Integer id, @Projected(through = PetLink.class) List<Owner> owners) implements Projection<Integer> {}

    @ProjectionOf(City.class)
    private record NoKeyToParent(@PK Integer id, @Projected(through = Pet.class) List<Owner> owners) implements Projection<Integer> {}

    @ProjectionOf(PetType.class)
    private record NoKeyToElement(@PK Integer id, @Projected(through = Pet.class) List<City> cities) implements Projection<Integer> {}

    /** A pair refers to its pets twice, and the list does not say by which key. */
    @ProjectionOf(Pet.class)
    private record AmbiguousParent(@PK Integer id, @Projected(through = PetPair.class) List<Pet> others) implements Projection<Integer> {}

    @ProjectionOf(Pet.class)
    private record UnknownKey(@PK Integer id, @Projected(value = "third", through = PetPair.class) List<Pet> others)
            implements Projection<Integer> {}

    /** Names a key of the pair that does not refer to the type. */
    @ProjectionOf(PetType.class)
    private record KeyToAnotherType(@PK Integer id, @Projected(value = "first", through = PetPair.class) List<Pet> pets)
            implements Projection<Integer> {}

    private record Handover(@PK Integer id, @FK PetType type, @FK Owner from, @FK Owner to) implements Entity<Integer> {}

    @ProjectionOf(PetType.class)
    private record AmbiguousElement(@PK Integer id, @Projected(through = Handover.class) List<Owner> owners) implements Projection<Integer> {}

    /** A type that cannot be read itself. */
    private record InvalidHolder(@PK Integer id, @FK PetType type, @FK Owner owner, List<Pet> pets) implements Entity<Integer> {}

    @ProjectionOf(PetType.class)
    private record ThroughInvalidHolder(@PK Integer id, @Projected(through = InvalidHolder.class) List<Owner> owners) implements Projection<Integer> {}

    @Test
    void listThatCannotGoThroughTheTypeItNamesIsRefused() {
        assertMessage(ThroughOnColumn.class, "ThroughOnColumn.name is not a list of rows, so through and joined do not apply to it. "
                + "Remove them from @Projected.");
        assertMessage(ThroughProjection.class, "ThroughProjection.owners cannot go through PetName. The type to go through is a record or data class "
                + "that maps a table or a query by itself, and not a sealed entity, one of its subtypes or a type with @ProjectionOf.");
        assertRefused(ThroughSubtype.class, "ThroughSubtype.owners cannot go through JoinedCat. The type to go through is a record or data class");
        assertMessage(ThroughKeyless.class, "ThroughKeyless.owners cannot go through Keyless, which has no primary key. Declare the key of "
                + "Keyless with @PK.");
        assertMessage(ThroughQuery.class, "ThroughQuery.owners cannot go through PetLink, which reads a query. Declare a list of PetLink "
                + "instead, or of a projection of it.");
        assertMessage(NoKeyToParent.class, "NoKeyToParent.owners cannot be read: Pet declares no foreign key to City. "
                + "Name the path from Pet to the foreign key with @Projected(\"...\").");
        assertMessage(NoKeyToElement.class, "NoKeyToElement.cities cannot be read: Pet declares no foreign key to City. The list holds rows "
                + "of the type it goes through, or the rows they refer to.");
        assertMessage(AmbiguousParent.class, "AmbiguousParent.others is ambiguous: PetPair refers to Pet by more than one foreign key: "
                + "PetPair.first, PetPair.second. Name the one to follow: @Projected(\"first\", through = PetPair).");
        assertMessage(UnknownKey.class, "UnknownKey.others follows the path 'third' from PetPair, but PetPair has no component 'third'.");
        assertMessage(KeyToAnotherType.class, "KeyToAnotherType.pets follows the path 'first' from PetPair, which refers to Pet. The path of a "
                + "list ends at a foreign key to PetType.");
        assertMessage(AmbiguousElement.class, "AmbiguousElement.owners is ambiguous: Handover refers to Owner by more than one foreign key: "
                + "Handover.from, Handover.to. Declare a list of Handover instead, or of a projection of it, which holds the keys it shows.");
        assertRefused(ThroughInvalidHolder.class, "InvalidHolder.pets holds rows of Pet, which only a projection with @ProjectionOf can have.");
    }

    @ProjectionOf(Pet.class)
    private record WrongPath(@PK Integer id, @Projected("owner.lastNme") String lastName) implements Projection<Integer> {}

    @ProjectionOf(Pet.class)
    private record BeyondColumn(@Projected("name.first") String first) implements Data {}

    @ProjectionOf(Adoption.class)
    private record ThroughSealed(@Projected("animal.name") String name) implements Data {}

    @DbTable("adoption")
    private record Adoption(@PK Integer id, @FK Animal animal) implements Entity<Integer> {}

    @ProjectionOf(Pet.class)
    private record NotNullable(@Projected("owner.lastName") String lastName) implements Data {}

    @ProjectionOf(Pet.class)
    private record OtherType(@Nullable @Projected("owner.lastName") Integer lastName) implements Data {}

    @ProjectionOf(Pet.class)
    private record KeyOfOtherRow(@PK @Projected("owner.id") Integer ownerId) implements Projection<Integer> {}

    @ProjectionOf(Pet.class)
    private record KeyOfOtherColumn(@PK @Projected("name") String name) implements Projection<String> {}

    private record Tag(String value) {}

    public static class TagConverter implements Converter<String, Tag> {
        @Override
        public @Nullable String toDatabase(@Nullable Tag value) {
            return value == null ? null : value.value();
        }

        @Override
        public @Nullable Tag fromDatabase(@Nullable String dbValue) {
            return dbValue == null ? null : new Tag(dbValue);
        }
    }

    @DbTable("pet")
    private record TaggedPet(@PK Integer id, @Convert(converter = TagConverter.class) Tag name) implements Entity<Integer> {}

    @ProjectionOf(TaggedPet.class)
    private record BeyondConverter(@Projected("name.value") String tag) implements Data {}

    @ProjectionOf(Pet.class)
    private record NoForeignKey(@FK @Projected("name") Owner owner) implements Data {}

    @ProjectionOf(Pet.class)
    private record OtherForeignKey(@Nullable @Projected("owner") City owner) implements Data {}

    @ProjectionOf(Pet.class)
    private record NamedColumn(@DbColumn("n") @Projected("name") String petName) implements Data {}

    @ProjectionOf(Pet.class)
    private record StatesNothing(@Projected String name) implements Data {}

    @ProjectionOf(Pet.class)
    private record PetWithList(@PK Integer id, @Projected("name") String title, List<Visit> visits) implements Projection<Integer> {}

    @DbTable("visit")
    private record VisitOfList(@PK Integer id, @FK Ref<PetWithList> pet) implements Entity<Integer> {}

    @ProjectionOf(VisitOfList.class)
    private record PathToList(@Projected("pet.visits") Integer visits) implements Data {}

    @ProjectionOf(VisitOfList.class)
    private record PathToPath(@Projected("pet.title") String title) implements Data {}

    @ProjectionOf(Visit.class)
    private record UniqueInOtherRow(@UK @Projected("pet.name") String petName) implements Data {}

    @ProjectionOf(PetExtension.class)
    private record UniqueBeyondKey(@UK @Projected("pet.name") String petName) implements Data {}

    @ProjectionOf(VisitWithCompoundFK.class)
    private record UniquePartOfKey(@UK @Projected("vetSpecialty.id.vetId") Integer vetId) implements Data {}

    @Test
    void pathThatDoesNotFitTheComponentIsRefused() {
        assertMessage(WrongPath.class, "WrongPath.lastName follows the path 'owner.lastNme' from Pet, but Owner has no component 'lastNme'.");
        assertMessage(BeyondColumn.class, "BeyondColumn.first follows the path 'name.first' from Pet, but 'name' is one column, which has no "
                + "components.");
        assertMessage(ThroughSealed.class, "ThroughSealed.name follows the path 'animal.name' from Adoption, but Animal is a sealed type, "
                + "whose components differ per row. End the path at the foreign key to it.");
        assertMessage(NotNullable.class, "NotNullable.lastName is not nullable, but Pet.owner on its path is. Declare it nullable.");
        assertMessage(OtherType.class, "OtherType.lastName has type Integer, but Pet.owner.lastName has type String. Use that type, or select "
                + "a converter with @Convert.");
        assertMessage(KeyOfOtherRow.class, "KeyOfOtherRow.ownerId is marked as @PK, but Pet.owner.id is not the primary key of Pet. Remove @PK.");
        assertMessage(KeyOfOtherColumn.class, "KeyOfOtherColumn.name is marked as @PK, but Pet.name is not the primary key of Pet. Remove @PK.");
        assertMessage(UniqueInOtherRow.class, "UniqueInOtherRow.petName is marked as @UK, but Visit.pet.name is a column of another row "
                + "and no key of Visit. Remove @UK.");
        assertMessage(UniqueBeyondKey.class, "UniqueBeyondKey.petName is marked as @UK, but PetExtension.pet.name is a column of another row "
                + "and no key of PetExtension. Remove @UK.");
        assertMessage(UniquePartOfKey.class, "UniquePartOfKey.vetId is marked as @UK, but VisitWithCompoundFK.vetSpecialty.id.vetId is a "
                + "column of another row and no key of VisitWithCompoundFK. Remove @UK.");
        assertMessage(BeyondConverter.class, "BeyondConverter.tag follows the path 'name.value' from TaggedPet, but 'name' is one column, "
                + "which has no components.");
        assertMessage(NoForeignKey.class, "NoForeignKey.owner is marked as @FK, but Pet.name is no foreign key. Remove @FK.");
        assertRefused(OtherForeignKey.class, "OtherForeignKey.owner refers to City, but the foreign key Pet.owner refers to Owner.");
        assertMessage(NamedColumn.class, "NamedColumn.petName takes its column from Pet.name. Remove the column name.");
        assertMessage(StatesNothing.class, "StatesNothing.name has a @Projected that names no path and no type to go through, and joins "
                + "nothing. Remove @Projected.");
        assertMessage(PathToList.class, "PathToList.visits follows the path 'pet.visits' from VisitOfList, but 'visits' is a list of "
                + "PetWithList, which holds rows of another table.");
        assertMessage(PathToPath.class, "PathToPath.title follows the path 'pet.title' from VisitOfList, but PetWithList maps 'title' by path "
                + "itself. Refer to Pet in place of PetWithList.");
    }

    @DbTable("pet")
    private record PathOnEntity(@PK Integer id, @Projected("name") String title) implements Entity<Integer> {}

    private record TitlePart(@Projected("name") String title) {}

    @DbTable("pet")
    private record PathInInlineRecord(@PK Integer id, TitlePart part) implements Entity<Integer> {}

    @ProjectionOf(Pet.class)
    private record PetTitle(@PK Integer id, @Projected("name") String title) implements Projection<Integer> {}

    @DbTable("visit")
    private record VisitOfTitle(@PK Integer id, @FK PetTitle pet) implements Entity<Integer> {}

    private record Subject(@FK PetTitle pet) {}

    @DbTable("visit")
    private record VisitOfSubject(@PK Integer id, Subject subject) implements Entity<Integer> {}

    @QueryColumn(field = "nameLower", type = String.class)
    @ProjectionOf(Pet.class)
    private record WithQueryColumn(@PK Integer id, @Projected("name") String title) implements Projection<Integer> {}

    @Test
    void pathOutsideAProjectionOfASourceIsRefused() {
        String message = " is not a component of a projection with @ProjectionOf, so @Projected does not apply to it. Remove @Projected.";
        assertMessage(PathOnEntity.class, "PathOnEntity.title" + message);
        assertMessage(PathInInlineRecord.class, "TitlePart.title" + message);
        String held = " refers to PetTitle, which maps a component by path from Pet. Such a projection is part of a projection with "
                + "@ProjectionOf, and of no other type. Refer to it as Ref<PetTitle>, or to Pet.";
        assertMessage(VisitOfTitle.class, "VisitOfTitle.pet" + held);
        assertMessage(VisitOfSubject.class, "Subject.pet" + held);
        assertMessage(WithQueryColumn.class, "WithQueryColumn maps a component by path, so its query column 'nameLower' is one of Pet. "
                + "Declare it on Pet.");
    }

    @ProjectionOf(Owner.class)
    private record ListPathToColumn(@PK Integer id, @Projected("pet.name") List<Visit> visits) implements Projection<Integer> {}

    @ProjectionOf(Owner.class)
    private record ListPathToOther(@PK Integer id, @Projected("pet") List<Visit> visits) implements Projection<Integer> {}

    @ProjectionOf(Owner.class)
    private record ListPathToNothing(@PK Integer id, @Projected("pet.keeper") List<Visit> visits) implements Projection<Integer> {}

    @Test
    void pathOfAListLeadsToTheProjection() {
        String end = " The path of a list ends at a foreign key to Owner.";
        assertMessage(ListPathToColumn.class, "ListPathToColumn.visits follows the path 'pet.name' from Visit, which is no foreign key." + end);
        assertMessage(ListPathToOther.class, "ListPathToOther.visits follows the path 'pet' from Visit, which refers to Pet." + end);
        assertMessage(ListPathToNothing.class, "ListPathToNothing.visits follows the path 'pet.keeper' from Visit, but Pet has no component "
                + "'keeper'.");
    }

    private record CityTypeKey(int cityId, int typeId) {}

    /** Two coupling tables between a city and a pet type: the key of each is its two foreign keys, and each has a table. */
    private record CityType(@PK(generation = NONE) CityTypeKey id,
                            @Persist(insertable = false) @FK City city,
                            @Persist(insertable = false) @FK PetType type) implements Entity<CityTypeKey> {}

    @DbTable("city_type_history")
    private record CityTypeAgain(@PK(generation = NONE) CityTypeKey id,
                                 @Persist(insertable = false) @FK City city,
                                 @Persist(insertable = false) @FK PetType type) implements Entity<CityTypeKey> {}

    @ProjectionOf(City.class)
    private record CityWithTypes(@PK Integer id, List<PetType> types) implements Projection<Integer> {}

    /** A pet connects a type and an owner, and has a key of its own. */
    @ProjectionOf(PetType.class)
    private record TypeWithOwners(@PK Integer id, List<Owner> owners) implements Projection<Integer> {}

    /** Nothing but the type itself refers to a type. */
    @ProjectionOf(PetType.class)
    private record TypeWithTypes(@PK Integer id, List<PetType> types) implements Projection<Integer> {}

    @Test
    void listWithoutOneCouplingTableIsRefused() {
        assertMessage(CityWithTypes.class, "CityWithTypes.types is ambiguous: CityType and CityTypeAgain each connect City and PetType. "
                + "Name one of them with @Projected(through = ...).");
        assertMessage(TypeWithOwners.class, "TypeWithOwners.owners cannot be read: Owner declares no foreign key to PetType, and no entity "
                + "whose primary key is a foreign key to each of them connects the two. Name the type that connects them with "
                + "@Projected(through = ...), or the path from Owner to PetType with @Projected(\"...\").");
        assertRefused(TypeWithTypes.class, "TypeWithTypes.types cannot be read: PetType declares no foreign key to PetType, and no entity");
    }

    @Test
    void listThatReadsItselfOrIsPartOfAnotherRowIsRefused() {
        assertRefused(CyclicOwner.class, "CyclicOwner reads itself without end: CyclicOwner.pets -> CyclicPet.owner -> CyclicOwner.");
        assertRefused(CyclicPet.class, "CyclicPet reads itself without end: CyclicPet.owner -> CyclicOwner.pets -> CyclicPet.");
        assertRefused(NodeView.class, "NodeView reads itself without end: NodeView.children -> NodeView.");
        assertRefused(PetWithOwner.class, "PetWithOwner.owner refers to OwnerWithPets, which has a list.");
    }

    private record Wrapper(OwnerWithPets owner, long count) {}

    @Test
    void listInAPlainRecordIsRefusedBeforeTheQueryRuns() {
        var query = orm.query("SELECT 1, 1");
        var exception = assertThrows(RuntimeException.class, () -> query.getResultList(Wrapper.class));
        assertTrue(exception.getMessage().contains("Wrapper.owner.pets is a list"), exception.getMessage());
    }

    @ProjectionOf(Pet.class)
    private record PetWithOwnerRef(@PK Integer id, @FK Ref<OwnerWithPets> owner) implements Projection<Integer> {}

    @Test
    void referenceToAProjectionWithListsIsNotFetchedInline() {
        var builder = orm.selectFrom(PetWithOwnerRef.class);
        var path = Metamodel.<PetWithOwnerRef, OwnerWithPets>of(PetWithOwnerRef.class, "owner");
        var exception = assertThrows(RuntimeException.class, () -> builder.fetch(path));
        assertTrue(exception.getMessage().contains("it references OwnerWithPets, which has a list"), exception.getMessage());
    }

    @SuppressWarnings("rawtypes")
    public static class PetNames implements Converter<String, List> {
        @Override
        public String toDatabase(@Nullable List value) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List fromDatabase(@Nullable String value) {
            return List.of(new PetName(1, value));
        }
    }

    private record Listing(@PK Integer id, String pets, List<String> tags) implements Entity<Integer> {}

    @ProjectionOf(Listing.class)
    private record ConvertedList(@PK Integer id, @Convert(converter = PetNames.class) List<PetName> pets)
            implements Projection<Integer> {}

    @ProjectionOf(Listing.class)
    private record ScalarList(@PK Integer id, List<String> tags) implements Projection<Integer> {}

    @Test
    void listThatIsNoRelationshipStaysAColumn() {
        for (var type : List.<Class<? extends Projection<Integer>>>of(ConvertedList.class, ScalarList.class)) {
            assertEquals(2, orm.model(type).columns().size(), type::getSimpleName);
        }
    }

    /** What an entity maps can be left out, renamed components apart. */
    @ProjectionOf(Pet.class)
    private record ValidPet(@PK Integer id, @FK PetType type, @Nullable @FK Owner owner, LocalDate birthDate)
            implements Projection<Integer> {}

    @ProjectionOf(Owner.class)
    private record ValidOwner(@PK int id, Address address, List<ValidPet> pets) implements Projection<Integer> {}

    @Test
    void validProjectionHasTheColumnsOfItsEntity() {
        assertEquals("pet", orm.model(ValidPet.class).name());
        assertEquals(List.of("id", "address", "city_id", "name"),
                orm.model(ValidOwner.class).columns().stream().map(column -> column.name()).toList());
    }

    @ProjectionOf(JoinedCat.class)
    private record OfJoinedSubtype(@PK Integer id) implements Projection<Integer> {}

    @ProjectionOf(Pet.class)
    private interface PetShape extends Projection<Integer> {}

    @ProjectionOf(Owner.class)
    private record InterfaceList(@PK Integer id, List<PetShape> pets) implements Projection<Integer> {}

    @SuppressWarnings("rawtypes")
    @ProjectionOf(Pet.class)
    private record RawReference(@PK Integer id, @FK Ref owner) implements Projection<Integer> {}

    private record Price(@PK Integer id, @Convert(converter = CentsConverter.class) Cents price) implements Entity<Integer> {}

    private record Cents(int amount) {}

    public static class CentsConverter implements Converter<Integer, Cents> {
        @Override
        public Integer toDatabase(@Nullable Cents value) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Cents fromDatabase(@Nullable Integer value) {
            throw new UnsupportedOperationException();
        }
    }

    @ProjectionOf(Price.class)
    private record PriceAsNumber(@PK Integer id, Integer price) implements Projection<Integer> {}

    @Test
    void furtherMappingsThatCannotBeReadAreRefused() {
        assertRefused(OfJoinedSubtype.class, "OfJoinedSubtype cannot be a projection of JoinedCat");
        assertRefused(InterfaceList.class, "InterfaceList.pets is a list of PetShape. The element of a list is an entity or a projection that is a record or data class");
        assertRefused(RawReference.class, "Ref must specify a Data type");
        assertRefused(PriceAsNumber.class, "PriceAsNumber.price has type Integer, but Price.price converts its column to Cents.");
    }

    /** A list in an element that cannot be read either. */
    @ProjectionOf(Pet.class)
    private record PetWithShapes(@PK Integer id, List<VisitShape> visits) implements Projection<Integer> {}

    @ProjectionOf(Visit.class)
    private interface VisitShape extends Projection<Integer> {}

    @ProjectionOf(Owner.class)
    private record OwnerWithShapes(@PK Integer id, List<PetWithShapes> pets) implements Projection<Integer> {}

    @ProjectionOf(Owner.class)
    private record RefList(@PK Integer id, List<Ref<Pet>> pets) implements Projection<Integer> {}

    @ProjectionOf(Listing.class)
    private record JsonList(@PK Integer id, @Json List<PetName> pets) implements Projection<Integer> {}

    @Test
    void listThatHoldsNoProjectionOrLacksItsConverterIsRefused() {
        assertRefused(OwnerWithShapes.class, "PetWithShapes.visits is a list of VisitShape. The element of a list is an entity or a projection that is a record or data class");
        assertRefused(RefList.class, "RefList.pets is not a component of Owner.");
        // Without a module that converts JSON, the list is a column that cannot be read, and not a relationship.
        assertRefused(JsonList.class, "JsonList.pets", "storm-jackson");
    }

    private record PlainPrice(@PK Integer id, @DbColumn("cents") Integer price) implements Entity<Integer> {}

    @ProjectionOf(PlainPrice.class)
    private record ConvertedPrice(@PK Integer id, @Convert(converter = CentsConverter.class) Cents price)
            implements Projection<Integer> {}

    @ProjectionOf(PlainPrice.class)
    private record RepeatedColumn(@PK Integer id, @DbColumn("cents") Integer price) implements Projection<Integer> {}

    /** The source has no key that the id type could differ from. */
    @ProjectionOf(Reading.class)
    private record ReadingWithIdType(double temperature) implements Projection<Integer> {}

    @Test
    void componentMayConvertTheColumnOrRepeatItsName() {
        for (var type : List.of(ConvertedPrice.class, RepeatedColumn.class)) {
            assertEquals(List.of("id", "cents"), orm.model(type).columns().stream().map(Column::name).toList());
        }
        assertEquals(1, orm.model(ReadingWithIdType.class).columns().size());
    }

    private record Nested(Wrapper wrapper) {}

    @Test
    void listAtAnyDepthOfAPlainRecordIsRefused() {
        var query = orm.query("SELECT 1, 1");
        var exception = assertThrows(RuntimeException.class, () -> query.getResultList(Nested.class));
        assertTrue(exception.getMessage().contains("Nested.wrapper.owner.pets is a list"), exception.getMessage());
    }

    private record State(@PK Integer id, @FK Ref<Capital> capital) implements Entity<Integer> {}

    private record Capital(@PK Integer id, @FK Ref<State> state) implements Entity<Integer> {}

    /** The foreign keys of the elements form a cycle that does not lead back to the list. */
    @ProjectionOf(State.class)
    private record StateView(@PK Integer id, @FK CapitalView capital) implements Projection<Integer> {}

    @ProjectionOf(Capital.class)
    private record CapitalView(@PK Integer id, @FK StateView state) implements Projection<Integer> {}

    @ProjectionOf(State.class)
    private record StateWithCapitals(@PK Integer id, List<CapitalView> capitals) implements Projection<Integer> {}

    @Test
    void cycleOfForeignKeysInAnElementIsReportedAsOne() {
        assertRefused(StateWithCapitals.class, "Cycle of non-Ref foreign keys: CapitalView -> StateView -> CapitalView.");
    }

    @ProjectionOf(Owner.class)
    private record WildcardList(@PK Integer id, List<? extends PetName> pets) implements Projection<Integer> {}

    @SuppressWarnings("rawtypes")
    private record RawListing(@PK Integer id, List pets) implements Entity<Integer> {}

    @SuppressWarnings("rawtypes")
    @ProjectionOf(RawListing.class)
    private record RawList(@PK Integer id, List pets) implements Projection<Integer> {}

    /** A projection may leave out the key, and then declares the id type of its entity or none. */
    @ProjectionOf(Owner.class)
    private record WithoutId(String firstName) implements Projection<Void> {}

    @Test
    void listIsRecognizedByItsElementType() {
        assertEquals(1, orm.model(WildcardList.class).columns().size());
        assertEquals(2, orm.model(RawList.class).columns().size());
        assertEquals(1, orm.model(WithoutId.class).columns().size());
    }

    private record EntityWithList(@PK Integer id, List<Pet> pets) implements Entity<Integer> {}

    private record EntityWithJoinedList(@PK Integer id, @Projected(through = Pet.class, joined = true) List<PetName> pets) implements Entity<Integer> {}

    private record ProjectionWithoutSource(@PK Integer id, List<PetName> pets) implements Projection<Integer> {}

    private record Details(Address address, List<Pet> pets) {}

    @ProjectionOf(Pet.class)
    private record PetData(String name) implements Data {}

    private record EntityWithDataList(@PK Integer id, List<PetData> pets) implements Entity<Integer> {}

    private record EntityWithInlineList(@PK Integer id, Details details) implements Entity<Integer> {}

    /** An inline record maps columns, also when the projection it is part of has a list. */
    @ProjectionOf(Owner.class)
    private record ProjectionWithInlineList(@PK Integer id, List<PetName> pets, Details details)
            implements Projection<Integer> {}

    private record OwnerOfListHolder(@PK Integer id, @FK EntityWithList holder) implements Entity<Integer> {}

    @Test
    void listOutsideAProjectionWithASourceIsRefused() {
        assertRefused(EntityWithList.class, "EntityWithList.pets holds rows of Pet, which only a projection with @ProjectionOf can have. Declare a List on such a projection, or map it to a column with @Json.");
        assertRefused(EntityWithJoinedList.class, "EntityWithJoinedList.pets holds rows of PetName, which only a projection with @ProjectionOf can have.");
        assertRefused(ProjectionWithoutSource.class, "ProjectionWithoutSource.pets holds rows of PetName, which only a projection with @ProjectionOf can have.");
        assertRefused(EntityWithDataList.class, "EntityWithDataList.pets holds rows of PetData, which only a projection with @ProjectionOf can have.");
        assertRefused(OwnerOfListHolder.class, "EntityWithList.pets holds rows of Pet");
        assertRefused(EntityWithInlineList.class, "Details.pets holds rows of Pet, which only a projection with @ProjectionOf can have.");
        assertRefused(ProjectionWithInlineList.class, "Details.pets holds rows of Pet, which only a projection with @ProjectionOf can have.");
    }

    @ProjectionOf(Owner.class)
    private record WithSet(@PK Integer id, Set<PetName> pets) implements Projection<Integer> {}

    @ProjectionOf(Owner.class)
    private record WithCollection(@PK Integer id, @Projected(through = Pet.class, joined = true) Collection<? extends PetName> pets) implements Data {}

    @ProjectionOf(Owner.class)
    private record WithMap(@PK Integer id, Map<Integer, PetName> pets) implements Data {}

    @ProjectionOf(Owner.class)
    private record WithArray(@PK Integer id, PetName[] pets) implements Data {}

    @ProjectionOf(Owner.class)
    private record WithArrayList(@PK Integer id, ArrayList<PetName> pets) implements Data {}

    private record EntityWithSet(@PK Integer id, Set<Pet> pets) implements Entity<Integer> {}

    @Test
    void rowsAreReadAsAListOnly() {
        for (var type : List.<Class<? extends Data>>of(WithSet.class, WithCollection.class, WithMap.class, WithArray.class,
                WithArrayList.class)) {
            assertRefused(type, type.getSimpleName() + ".pets holds rows of PetName, which are read as a List. Declare it as List<PetName>.");
        }
        assertRefused(EntityWithSet.class, "EntityWithSet.pets holds rows of Pet, which only a projection with @ProjectionOf can have.");
    }

    private record EntityWithListColumn(@PK Integer id, @Convert(converter = PetNames.class) List<PetName> pets)
            implements Entity<Integer> {}

    @ProjectionOf(EntityWithListColumn.class)
    private record ListColumnView(@PK Integer id, List<PetName> pets) implements Projection<Integer> {}

    /** A record that is filled by its caller, such as from a grouped result. */
    private record GroupedPets(@FK Owner owner, List<Pet> pets) implements Data {}

    private record Values(@PK Integer id, Set<String> tags, Map<String, Integer> counts, ByteBuffer image)
            implements Entity<Integer> {}

    @ProjectionOf(Values.class)
    private record WithValues(@PK Integer id, Set<String> tags, Map<String, Integer> counts, ByteBuffer image) implements Data {}

    @Test
    void listThatIsAColumnOrIsFilledByTheCallerIsLeftAlone() {
        assertEquals(2, orm.model(EntityWithListColumn.class).columns().size());
        assertEquals(2, orm.model(ListColumnView.class).columns().size());
        assertDoesNotThrow(() -> orm.model(GroupedPets.class));
        assertEquals(4, orm.model(WithValues.class).columns().size());
    }

    @ProjectionOf(Owner.class)
    private record JoinedColumn(@PK Integer id, @Projected(through = Pet.class, joined = true) String firstName) implements Projection<Integer> {}

    private record JoinedEntityColumn(@PK Integer id, @Projected(through = Pet.class, joined = true) String name) implements Entity<Integer> {}

    @ProjectionOf(Owner.class)
    private record JoinedTwice(@PK Integer id,
                               @Projected(through = Pet.class, joined = true) List<PetName> pets,
                               @Projected(through = Pet.class, joined = true) List<PetName> others)
            implements Projection<Integer> {}

    @Test
    void joinedIsRefusedWhereItCannotApply() {
        assertRefused(JoinedColumn.class, "JoinedColumn.firstName is not a list of rows, so through and joined do not apply to it.");
        assertRefused(JoinedEntityColumn.class, "JoinedEntityColumn.name is not a component of a projection with @ProjectionOf");
        assertRefused(JoinedTwice.class, "JoinedTwice.pets and JoinedTwice.others are joined to the same rows of JoinedTwice, and would multiply each other's rows. Keep joined on one of them.");
    }
}
