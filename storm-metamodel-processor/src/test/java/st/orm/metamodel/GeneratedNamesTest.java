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
package st.orm.metamodel;

import static java.util.Locale.ROOT;
import static java.util.stream.Collectors.joining;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static st.orm.metamodel.MetamodelProcessorTest.compiledFoundationClasses;
import static st.orm.metamodel.MetamodelProcessorTest.jarOf;

import jakarta.annotation.Nonnull;
import java.io.File;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;
import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaFileObject;
import javax.tools.ToolProvider;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Records whose components or types are named like something in the generated code, and records whose components have a
 * generic type.
 */
class GeneratedNamesTest {

    private static String libraries;

    @TempDir
    private Path tempDir;

    @BeforeAll
    static void compileFoundation(@TempDir Path directory) throws Exception {
        libraries = compiledFoundationClasses(directory) + File.pathSeparator + jarOf(Nonnull.class)
                + File.pathSeparator + jarOf(Nullable.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"getter", "INSTANCE", "nullable", "java", "st", "Objects", "Metamodel", "Float", "Double",
            "Pet$Metamodel", "Unique", "String", "name"})
    void componentName(String name) throws Exception {
        assertCompiles("""
                import st.orm.*;
                record Owner(@PK Integer id, java.lang.String lastName) implements Entity<Integer> {}
                record Address(java.lang.String street, float NAME) {}
                @QueryColumn(field = "NAME", type = Integer.class)
                record City(@PK Integer id, float size) implements Entity<Integer> {}
                record Pet(@PK Integer id, java.lang.String NAME, java.lang.String NAME_, double weight, float size,
                           byte[] photo, Address address, @FK Ref<Owner> owner, @FK City city) implements Entity<Integer> {}
                record Kennel(@PK Integer id, @FK Owner NAME) implements Entity<Integer> {}
                record Stay(@PK Integer id, @FK Ref<Owner> NAME) implements Entity<Integer> {}
                record Visit(@PK Integer id, @FK Pet pet, @FK @UK Pet other, @FK Ref<Pet> reference) implements Entity<Integer> {}
                class Paths {
                    java.lang.Object[] paths = {
                            Pet_.NAME, Pet_.address.NAME, Pet_.owner.lastName, Pet_.city.NAME, Kennel_.NAME.lastName,
                            Stay_.NAME.lastName, Visit_.pet.NAME, Visit_.other.NAME, Visit_.other.address.NAME,
                            Visit_.reference.NAME};
                }
                """.replace("NAME", name));
    }

    @ParameterizedTest
    @ValueSource(strings = {"Key", "Outer", "KeyDelegate", "Unique", "Builder", "T", "Metamodel", "AbstractMetamodel",
            "AbstractKeyMetamodel", "Abstract", "AbstractKey", "Navigable", "AbstractNavigable", "Generated", "Objects",
            "List", "Arrays", "Collections", "Ref", "Data", "Float", "Double", "Integer", "String", "Object", "Class",
            "Override", "SuppressWarnings", "UnsupportedOperationException"})
    void typeName(String name) throws Exception {
        assertCompiles("""
                import st.orm.Entity;
                import st.orm.FK;
                import st.orm.PK;
                import st.orm.QueryColumn;
                import st.orm.UK;
                @QueryColumn(field = "visits", type = java.lang.Integer.class)
                record NAME(@PK java.lang.Integer id, java.lang.String name, float size, @FK st.orm.Ref<NAME> parent)
                        implements Entity<java.lang.Integer> {}
                record Pet(@PK java.lang.Integer id, @FK NAME one, @FK st.orm.Ref<NAME> two, @FK @UK NAME three,
                           java.lang.String name, float size, double weight, byte[] photo) implements Entity<java.lang.Integer> {}
                record Visit(@PK java.lang.Integer id, @FK Pet pet, @FK st.orm.Ref<Pet> reference) implements Entity<java.lang.Integer> {}
                class Paths {
                    java.lang.Object[] paths = {
                            NAME_.name, NAME_.parent.name, Pet_.one.name, Pet_.two.name, Pet_.three.name, Visit_.pet.one.name,
                            Visit_.reference.two.name, NAME_.builder(), Pet_.builder().two(1)};
                }
                """.replace("NAME", name));
    }

    @ParameterizedTest
    @ValueSource(strings = {"Key", "Outer", "KeyDelegate", "Unique", "Builder", "T", "Metamodel", "AbstractMetamodel",
            "Abstract", "AbstractKey", "Navigable", "Generated", "Objects", "List", "String", "Object", "Class", "Override"})
    void nameOfAnInlineRecordThatEnclosesAnEntity(String name) throws Exception {
        assertCompiles("""
                import st.orm.Entity;
                import st.orm.FK;
                import st.orm.PK;
                record NAME(int low, int high) {
                    record Pet(@PK java.lang.Integer id, java.lang.String name, NAME size) implements Entity<java.lang.Integer> {}
                }
                record Visit(@PK NAME id, java.lang.String name, NAME size, @FK NAME.Pet pet, @FK st.orm.Ref<NAME.Pet> reference)
                        implements Entity<NAME> {}
                class Paths {
                    java.lang.Object[] paths = {
                            NAME_.Pet_.name, NAME_.Pet_.size.low, Visit_.id.high, Visit_.size.low, Visit_.pet.size.low,
                            Visit_.reference.name, NAME_.builder(), Visit_.builder().reference(1)};
                }
                """.replace("NAME", name));
    }

    /** A type of another package is written in full, so its name clashes with nothing. */
    @Test
    void typeOfAnotherPackageNamedLikeAGeneratedName() throws Exception {
        assertCompiles("""
                import java.util.concurrent.TimeUnit;
                import st.orm.*;
                record Pet(@PK Integer id, java.lang.management.LockInfo[] locks, TimeUnit unit) implements Entity<Integer> {}
                class Paths { Object[] paths = {Pet_.locks, Pet_.unit}; }
                """);
    }

    /** The name of a private member of a generated class leaves the names of the components alone. */
    /** A type can have the name of another type with a word added, also one that says what a generated class is for. */
    @ParameterizedTest
    @ValueSource(strings = {"PetRef", "PetNullable", "NavigablePet", "PetNavigable", "PetMetamodel", "PetRefMetamodel",
            "PetInstantiator", "House_Pet", "House_PetRef"})
    void typeNamedLikeAnotherType(String name) throws Exception {
        assertCompiles("""
                import org.jspecify.annotations.Nullable;
                import st.orm.*;
                record Owner(@PK Integer id, String lastName) implements Entity<Integer> {}
                record Pet(@PK Integer id, String name, @FK Owner owner) implements Entity<Integer> {}
                record NAME(@PK Integer id, String label, @FK Owner owner) implements Entity<Integer> {}
                class House {
                    record Pet(@PK Integer id, String nickname, @FK Owner owner) implements Entity<Integer> {}
                }
                record Visit(@PK Integer id, @FK Pet pet, @Nullable @FK Pet former, @FK Ref<Pet> reference,
                             @FK NAME other, @Nullable @FK NAME formerOther, @FK Ref<NAME> otherReference,
                             @FK House.Pet housed, @FK House.@Nullable Pet formerHoused,
                             @FK Ref<House.Pet> housedReference) implements Entity<Integer> {}
                record Invoice(@PK Integer id, @FK Ref<Visit> visit) implements Entity<Integer> {}
                class Paths {
                    Object[] paths = {
                            Visit_.pet.name, Visit_.former.name, Visit_.reference.name, Visit_.reference.owner.lastName,
                            Visit_.other.label, Visit_.formerOther.label, Visit_.otherReference.label,
                            Visit_.housed.nickname, Visit_.formerHoused.nickname, Visit_.housedReference.nickname,
                            Invoice_.visit.pet.name, Invoice_.visit.other.label, Invoice_.visit.housed.nickname};
                }
                """.replace("NAME", name));
    }

    @ParameterizedTest
    @ValueSource(strings = {"Metamodel", "NullableMetamodel", "RefMetamodel", "NavigableMetamodel", "Instantiator"})
    void memberTypeNamedLikeAGeneratedClass(String name) throws Exception {
        assertEquals("Pet.NAME has the name of a class that is generated for Pet: clinic.Pet$NAME. Rename Pet.NAME."
                        .replace("NAME", name), firstError("""
                import st.orm.*;
                record Pet(@PK Integer id, String name) implements Entity<Integer> {
                    interface NAME {}
                }
                record Visit(@PK Integer id, @FK Ref<Pet> pet) implements Entity<Integer> {}
                record Invoice(@PK Integer id, @FK Visit visit, @FK Ref<Visit> reference) implements Entity<Integer> {}
                """.replace("NAME", name), ""));
    }

    @Test
    void typeNamedLikeAMetamodel() throws Exception {
        assertEquals("Pet_ has the name of a class that is generated for Pet: clinic.Pet_. Rename Pet_.", firstError("""
                import st.orm.*;
                record Pet(@PK Integer id, String name) implements Entity<Integer> {}
                record Pet_(@PK Integer id, String name) implements Entity<Integer> {}
                """, ""));
    }

    /** The reference metamodel of a type is generated where it is first needed, which can be another module. */
    @Test
    void referenceToATypeOfAnotherModule() throws Exception {
        String library = compileLibrary("""
                import st.orm.*;
                class Model {
                    record Owner(@PK Integer id, String lastName) implements Entity<Integer> {}
                    record Kennel(@PK Integer id, String name) implements Entity<Integer> {
                        interface RefMetamodel {}
                    }
                }
                record Pet(@PK Integer id, String name, @FK Model.Owner owner) implements Entity<Integer> {}
                record PetRef(@PK Integer id, String label) implements Entity<Integer> {}
                record Home(@PK Integer id, @FK Ref<Model.Owner> owner) implements Entity<Integer> {}
                """);
        assertEquals("", compile("""
                import st.orm.*;
                record Visit(@PK Integer id, @FK Ref<Pet> pet, @FK Ref<PetRef> other, @FK Ref<Model.Owner> owner) implements Entity<Integer> {}
                class Paths {
                    Object[] paths = {Visit_.pet.name, Visit_.pet.owner.lastName, Visit_.other.label, Visit_.owner.lastName};
                }
                """, library));
        assertTrue(Files.exists(tempDir.resolve("generated/clinic/Pet$RefMetamodel.java")));
        assertFalse(Files.exists(tempDir.resolve("generated/clinic/Model$Owner$RefMetamodel.java")));
        assertEquals("Model.Kennel.RefMetamodel has the name of a class that is generated for Model.Kennel: "
                + "clinic.Model$Kennel$RefMetamodel. Rename Model.Kennel.RefMetamodel.", firstError("""
                import st.orm.*;
                record Stay(@PK Integer id, @FK Ref<Model.Kennel> kennel) implements Entity<Integer> {}
                """, library));
    }

    @Test
    void privateMembersKeepTheirNamesWithoutAClash() throws Exception {
        assertCompiles("""
                import st.orm.*;
                record Pet(@PK Integer id, String name) implements Entity<Integer> {}
                """);
        String metamodel = generated("Pet$Metamodel");
        assertTrue(metamodel.contains(" getter;"), metamodel);
        assertTrue(metamodel.contains(" INSTANCE = "), metamodel);
        assertTrue(generated("Pet_").contains("private boolean nameSet;"), generated("Pet_"));
    }

    @Test
    void componentOfAGenericRecord() throws Exception {
        assertCompiles("""
                import java.util.List;
                import st.orm.*;
                record Range<T extends Comparable<T>>(T low, T high) {}
                record Owner<N>(@PK Integer id, N name) implements Entity<Integer> {}
                record Stay(Range<Integer> days, String place) {}
                record Visit(@PK Integer id, Range<Integer> days, Stay stay, @UK Range<String> codes, @FK Owner<String> owner,
                             @Json Range<Integer> json) implements Entity<Integer> {}
                record Bill(@PK Integer id, @FK Visit visit, @FK Ref<Visit> reference) implements Entity<Integer> {}
                class Paths {
                    AbstractMetamodel<Visit, Range<?>, Range<Integer>> days = Visit_.days;
                    AbstractMetamodel<Visit, String, Range<Integer>> json = Visit_.json;
                    Object[] paths = {Visit_.stay.days, Visit_.codes, Visit_.owner, Bill_.visit.days,
                            Bill_.visit.stay.place, Bill_.reference.stay.days};
                }
                """);
        assertEquals(List.of("days", "stay", "codes"), inlinePaths("Visit$Metamodel"));
        assertEquals(List.of("days", "stay", "codes"), inlinePaths("Visit$NavigableMetamodel"));
        assertEquals(List.of("days"), inlinePaths("Stay$Metamodel"));
    }

    /** A type parameter can be part of the type of a component as well. */
    @Test
    void componentOfAGenericRecordThatHoldsGenericTypes() throws Exception {
        assertCompiles("""
                import java.util.List;
                import st.orm.*;
                record Names<T>(T[] values) {}
                record Codes<T>(List<? extends T> values) {}
                record Marks<T>(List<? super T> values, List<?> others) {}
                record Visit(@PK Integer id, Names<String> names, Codes<? extends Number> codes, Marks<? super Integer> marks,
                             List<?>[] lists) implements Entity<Integer> {}
                class Paths {
                    AbstractMetamodel<Visit, Names<?>, Names<String>> names = Visit_.names;
                    AbstractMetamodel<Visit, Codes<?>, Codes<? extends Number>> codes = Visit_.codes;
                    AbstractMetamodel<Visit, Marks<?>, Marks<? super Integer>> marks = Visit_.marks;
                    AbstractMetamodel<Visit, List<?>[], List<?>[]> lists = Visit_.lists;
                }
                """);
    }

    /** The components of a record with a type parameter none of them uses have types to name, so they have paths. */
    @Test
    void componentOfAGenericRecordWhoseComponentsAreNotGeneric() throws Exception {
        assertCompiles("""
                import st.orm.*;
                record Amount<C>(java.math.BigDecimal value, java.util.Map<String, byte[]> notes,
                                 java.util.List<? extends Number> rates) {}
                record Visit(@PK Integer id, Amount<String> cost) implements Entity<Integer> {}
                class Paths { Object[] paths = {Visit_.cost.value}; }
                """);
    }

    /** A private type has no metamodel, so an invalid one is left to the validation at startup. */
    @Test
    void privateTypeNextToAnEntity() throws Exception {
        assertCompiles("""
                import st.orm.*;
                class Clinic {
                    record Owner(@PK Integer id, String name) implements Entity<Integer> {}
                    @QueryColumn(field = "name", type = String.class)
                    private record Pet(@PK Integer id, String name) implements Entity<Integer> {}
                }
                class Paths { Object[] paths = {Clinic_.Owner_.name}; }
                """);
    }

    /** The instantiator and the builder name the type of each component. */
    @Test
    void componentsOfAPrivateType() throws Exception {
        assertEquals("""
                Pet.address uses the private type Address, which the generated code cannot access. Make Address package-private.
                Pet.colors uses the private type Color, which the generated code cannot access. Make Color package-private.
                Pet.sizes uses the private type Size, which the generated code cannot access. Make Size package-private.
                Pet.sitter uses the private type Sitter, which the generated code cannot access. Make Sitter package-private.
                Stay.room uses the private type Clinic, which the generated code cannot access. Make Clinic package-private.
                Animal.tag uses the private type Tag, which the generated code cannot access. Make Tag package-private.""", compile("""
                import java.util.List;
                import st.orm.*;
                record Pet(@PK Integer id, Address address, @Json List<? extends Color> colors, @Json Size[] sizes,
                           @FK Ref<Sitter> sitter, String name) implements Entity<Integer> {
                    private record Address(String street) {}
                    private enum Color { RED }
                    private enum Size { SMALL }
                    private record Sitter(@PK Integer id) implements Entity<Integer> {}
                }
                class Hospital {
                    private static class Clinic { record Room(int number) {} }
                    record Stay(@PK Integer id, Clinic.Room room) implements Entity<Integer> {}
                }
                class Zoo {
                    private record Tag(String value) {}
                    sealed interface Animal extends Entity<Integer> permits Cat { Tag tag(); }
                    private record Cat(@PK Integer id, Tag tag) implements Animal {}
                }
                class Paths { Object[] paths = {Pet_.name}; }
                """));
    }

    private static final String SEALED_MODEL = """
            import st.orm.*;
            record Owner(@PK Integer id, String lastName) implements Entity<Integer> {}
            record Address(String street) {}
            @Discriminator sealed interface Animal extends Entity<Integer> permits Cat, Dog {
                Integer id();
                String name();
                Owner owner();
                Ref<Owner> keeper();
                Address address();
            }
            record Cat(@PK Integer id, String name, @FK Owner owner, @FK Ref<Owner> keeper, Address address, boolean indoor)
                    implements Animal {}
            record Dog(@PK Integer id, String name, @FK Owner owner, @FK Ref<Owner> keeper, Address address, int weight)
                    implements Animal {}
            sealed interface Commentable extends Data permits Post { Integer id(); }
            record Post(@PK Integer id, String title) implements Commentable, Entity<Integer> {}
            record Adoption(@PK Integer id, @FK Ref<Animal> animal, @FK Ref<Commentable> target) implements Entity<Integer> {}
            record Visit(@PK Integer id, @FK Ref<Adoption> adoption) implements Entity<Integer> {}
            class Paths { Object[] paths = {PATHS}; }
            """;

    /** A sealed entity has a table of its own, which holds what the sealed interface declares. */
    @Test
    void fieldsBeyondAReferenceToASealedEntity() throws Exception {
        assertCompiles(SEALED_MODEL.replace("PATHS", """
                Adoption_.animal, Adoption_.animal.id, Adoption_.animal.name, Adoption_.animal.owner.lastName,
                Adoption_.animal.keeper.lastName, Adoption_.animal.address.street, Visit_.adoption.animal.name,
                Visit_.adoption.animal.owner.lastName"""));
    }

    /** A field of a subtype can be in a table of its own, and a polymorphic foreign key refers to one of several tables. */
    @ParameterizedTest
    @ValueSource(strings = {"Adoption_.animal.indoor", "Adoption_.animal.weight", "Adoption_.target.id"})
    void noFieldBeyondAReferenceForASubtypeOrAPolymorphicForeignKey(String path) throws Exception {
        assertTrue(compile(SEALED_MODEL.replace("PATHS", path)).contains("cannot find symbol"));
    }

    /** A sealed interface addresses a component as its records do. */
    @Test
    void getterOfASealedInterfaceThatIsStoredAsText() throws Exception {
        assertCompiles("""
                import st.orm.*;
                record Place(String street) {}
                @Discriminator sealed interface Animal extends Entity<Integer> permits Cat {
                    Integer id();
                    Place place();
                    int[] weights();
                }
                record Cat(@PK Integer id, @Json Place place, @Json int[] weights) implements Animal {}
                class Paths {
                    static final AbstractMetamodel<Animal, String, Place> PLACE = Animal_.place;
                    static final AbstractMetamodel<Animal, String, int[]> WEIGHTS = Animal_.weights;
                }
                """);
    }

    /** The value of a component is compared by its own type, which is not the type of its column. */
    @Test
    void arrayThatIsStoredAsText() throws Exception {
        assertCompiles("""
                import st.orm.*;
                sealed interface Animal extends Data permits Cat { int[] weights(); }
                record Cat(@PK Integer id, @Json int[] weights) implements Animal, Entity<Integer> {}
                """);
        assertTrue(generated("Cat$Metamodel").contains("return java.util.Arrays.equals(ra.weights(), rb.weights());"));
        assertTrue(generated("Animal$Metamodel").contains("return java.util.Arrays.equals(ra.weights(), rb.weights());"));
    }

    @Test
    void listThatTheCallerFills() throws Exception {
        assertCompiles("""
                import java.util.List;
                import st.orm.*;
                record Owner(@PK Integer id, String name) implements Entity<Integer> {}
                record Pet(@PK Integer id, @FK Owner owner) implements Entity<Integer> {}
                record OwnerPets(Owner owner, List<Pet> pets) implements Data {}
                class Paths {
                    AbstractMetamodel<OwnerPets, List<?>, List<Pet>> pets = OwnerPets_.pets;
                }
                """);
    }

    @Test
    void getterOfASealedInterfaceWithAGenericType() throws Exception {
        assertCompiles("""
                import java.util.List;
                import st.orm.*;
                record Range<T extends Comparable<T>>(T low, T high) {}
                @Discriminator sealed interface Animal extends Entity<Integer> permits Cat, Dog {
                    Integer id();
                    List<String> tags();
                    Range<Integer> weight();
                    Range<Integer> age();
                    Range<Integer> span();
                    Place place();
                }
                record Place(String street) {}
                class RangeConverter implements Converter<String, Range<Integer>> {
                    public String toDatabase(Range<Integer> value) { return null; }
                    public Range<Integer> fromDatabase(String value) { return null; }
                }
                class PlaceConverter implements Converter<String, Place> {
                    public String toDatabase(Place value) { return null; }
                    public Place fromDatabase(String value) { return null; }
                }
                record Cat(@PK Integer id, @Json List<String> tags, Range<Integer> weight, @Json Range<Integer> age,
                           @Convert(converter = RangeConverter.class) Range<Integer> span,
                           @Convert(converter = PlaceConverter.class) Place place) implements Animal {}
                record Dog(@PK Integer id, @Json List<String> tags, Range<Integer> weight, @Json Range<Integer> age,
                           @Convert(converter = RangeConverter.class) Range<Integer> span,
                           @Convert(converter = PlaceConverter.class) Place place) implements Animal {}
                sealed interface Room extends Data permits Suite { Range<Integer> size(); }
                final class Suite implements Room { public Range<Integer> size() { return null; } }
                class Paths {
                    Object[] paths = {Animal_.tags, Animal_.weight, Animal_.age, Cat_.tags, Cat_.weight, Room_.size};
                    AbstractMetamodel<Animal, Place, Place> place = Animal_.place;
                }
                """);
        assertEquals(List.of("weight"), inlinePaths("Animal$Metamodel"));
        assertEquals(List.of("weight"), inlinePaths("Cat$Metamodel"));
        assertEquals(List.of(), inlinePaths("Room$Metamodel"));
    }

    /** Type annotations are no part of the name of a type, whatever their arguments look like. */
    @Test
    void annotatedComponentType() throws Exception {
        assertCompiles("""
                import java.lang.annotation.*;
                import java.util.List;
                import st.orm.*;
                @Target(ElementType.TYPE_USE) @interface Size { int min(); int max(); }
                record Pet(@PK Integer id, @Size(min = 1, max = 20) String name, @Json List<@Size(min = 1, max = 2) String> tags,
                           @Size(min = 1, max = 2) int age, byte @Size(min = 1, max = 2) [] photo) implements Entity<Integer> {}
                class Paths { AbstractMetamodel<Pet, String, String> name = Pet_.name; }
                """);
    }

    /** A builder keeps apart the component {@code dataSet} and whether {@code data} is set. */
    @Test
    void builderOfARecordWithClashingNames() throws Exception {
        assertCompiles("""
                import st.orm.*;
                record Contact(String data, String dataSet) {}
                record Owner(@PK Integer id, Contact contact) implements Entity<Integer> {}
                class Paths {
                    static String build() {
                        Contact contact = Contact_.builder().data("a").dataSet("b").build();
                        return Contact_.builder(contact).data("c").build().toString();
                    }
                    static String missing() {
                        try {
                            return Contact_.builder().dataSet("b").build().toString();
                        } catch (IllegalStateException e) {
                            return e.getMessage();
                        }
                    }
                }
                """);
        assertEquals("Contact[data=c, dataSet=b]", invoke("build"));
        assertEquals("Cannot build Contact: no value for data.", invoke("missing"));
    }

    private Object invoke(String method) throws Exception {
        try (var loader = new URLClassLoader(new URL[] {tempDir.resolve("classes").toUri().toURL()},
                getClass().getClassLoader())) {
            var paths = loader.loadClass("clinic.Paths").getDeclaredMethod(method);
            paths.setAccessible(true);
            return paths.invoke(null);
        }
    }

    private String generated(String type) throws Exception {
        return Files.readString(tempDir.resolve("generated").resolve("clinic").resolve(type + ".java"));
    }

    /** Returns the paths of a generated class that stand for the columns of an inline record. */
    private List<String> inlinePaths(String type) throws Exception {
        return Pattern.compile("fieldBase \\+ \"(\\w+)\", true").matcher(generated(type)).results()
                .map(path -> path.group(1)).toList();
    }

    /** Compiles types of the package {@code clinic} with the processor. */
    private void assertCompiles(String types) throws Exception {
        assertEquals("", compile(types));
    }

    /** Compiles types of the package {@code clinic} with the processor, and returns the directory of their classes. */
    private String compileLibrary(String types) throws Exception {
        assertCompiles(types);
        Path library = Files.move(tempDir.resolve("classes"), tempDir.resolve("library"));
        Files.move(tempDir.resolve("generated"), tempDir.resolve("library-sources"));
        return library.toString();
    }

    /** Compiles types of the package {@code clinic} with the processor, and returns the errors. */
    private String compile(String types) throws Exception {
        return compile(types, "");
    }

    /** Returns the error the processor reports. The compiler adds an error for each use of the class that is not written. */
    private String firstError(String types, String library) throws Exception {
        return compile(types, library).lines().findFirst().orElse("");
    }

    private String compile(String types, String library) throws Exception {
        Path generatedSources = Files.createDirectories(tempDir.resolve("generated"));
        Path classes = Files.createDirectories(tempDir.resolve("classes"));
        Path source = Files.writeString(tempDir.resolve("Clinic.java"), "package clinic;\n" + types);
        var compiler = ToolProvider.getSystemJavaCompiler();
        var diagnostics = new DiagnosticCollector<JavaFileObject>();
        try (var fileManager = compiler.getStandardFileManager(diagnostics, null, StandardCharsets.UTF_8)) {
            var options = List.of("-d", classes.toString(), "-s", generatedSources.toString(), "-classpath",
                    library + File.pathSeparator + libraries);
            var task = compiler.getTask(null, fileManager, diagnostics, options, null,
                    fileManager.getJavaFileObjectsFromPaths(List.of(source)));
            task.setProcessors(List.of(new MetamodelProcessor(), new TypeIndexProcessor()));
            task.call();
        }
        return diagnostics.getDiagnostics().stream()
                .filter(diagnostic -> diagnostic.getKind() == Diagnostic.Kind.ERROR)
                .map(diagnostic -> diagnostic.getMessage(ROOT)).collect(joining("\n"));
    }
}
