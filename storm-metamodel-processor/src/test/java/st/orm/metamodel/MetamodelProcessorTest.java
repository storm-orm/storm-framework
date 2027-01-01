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

import static java.util.stream.Collectors.joining;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import jakarta.annotation.Nonnull;
import java.io.File;
import java.io.IOException;
import java.lang.reflect.Method;
import java.net.URISyntaxException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;
import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Compiles fixture sources with the processor attached and asserts on the generated files.
 *
 * <p>The fixtures compile against the actual storm-foundation sources via {@code -sourcepath}, so the
 * {@code st.orm.GenerateMetamodel} annotation the processor matches by name is the real one and the generated
 * code compiles against the real metamodel base classes. A jar dependency on storm-foundation is not an option
 * here: storm-foundation's own build runs this processor through {@code annotationProcessorPaths}, an edge the
 * reactor sorter cannot see, so a visible dependency in the other direction would order storm-foundation first
 * and break builds that start from an empty repository.</p>
 */
class MetamodelProcessorTest {

    @TempDir
    private Path tempDir;

    private record Compilation(boolean success, String errors, List<String> warnings, Path generatedSources, Path classes) {

        boolean generated(String relativePath) {
            return Files.exists(generatedSources.resolve(relativePath));
        }

        String generatedSource(String relativePath) throws IOException {
            return Files.readString(generatedSources.resolve(relativePath));
        }
    }

    /** A reference as a primary key identifies a row by the key it holds, with or without {@code @FK}. */
    @Test
    void projectionIsIdentifiedByTheKeyThatItsReferenceHolds() throws Exception {
        Compilation compilation = compile("Profile.java", """
                import st.orm.*;

                record Owner(@PK Integer id, String name) implements Entity<Integer> {}
                record Profile(@PK Ref<Owner> owner, String bio) implements Projection<Integer> {}
                @ProjectionOf(Profile.class) record ProfileView(Ref<Owner> owner, String bio) implements Projection<Integer> {}
                """);
        assertTrue(compilation.success(), compilation.errors());
    }

    @Test
    void generatesMetamodelForAnnotatedPlainRecord() throws Exception {
        Compilation compilation = compile("CityStats.java", """
                import st.orm.GenerateMetamodel;

                @GenerateMetamodel
                public record CityStats(String name, int inhabitants) {}
                """);
        assertTrue(compilation.success(), compilation.errors());
        assertTrue(compilation.generated("CityStats$Metamodel.java"),
                "expected a metamodel for the @GenerateMetamodel record");
        assertTrue(compilation.generated("CityStats$Instantiator.java"),
                "expected an instantiator for the @GenerateMetamodel record");
        assertTrue(Files.exists(compilation.classes().resolve("CityStats$Metamodel.class")),
                "expected the generated metamodel to compile");
        String cityStatsInterface = compilation.generatedSource("CityStats_.java");
        assertFalse(cityStatsInterface.contains("Metamodel<"),
                "the paths of the root metamodel interface are reserved for Data records:\n" + cityStatsInterface);
        assertTrue(cityStatsInterface.contains("static Builder builder()"),
                "a record that is not Data gets an interface with only its builder:\n" + cityStatsInterface);
        Path services = compilation.classes().resolve("META-INF/services/st.orm.mapping.Instantiator");
        assertTrue(Files.exists(services), "expected an instantiator service registration");
        assertTrue(Files.readString(services).contains("CityStats$Instantiator"));
    }

    @Test
    void generatesNullableChainVariantForEveryRecord() throws Exception {
        Compilation compilation = compile("CityStats.java", """
                import st.orm.GenerateMetamodel;

                @GenerateMetamodel
                public record CityStats(String name, int inhabitants) {}
                """);
        assertTrue(compilation.success(), compilation.errors());
        assertTrue(compilation.generated("CityStats$NullableMetamodel.java"),
                "expected a nullable-chain metamodel for the @GenerateMetamodel record");
        assertTrue(Files.exists(compilation.classes().resolve("CityStats$NullableMetamodel.class")),
                "expected the generated nullable-chain metamodel to compile");
    }

    @Test
    void selectsChildMetamodelByFieldNullability() throws Exception {
        Compilation compilation = compile("Owner.java", """
                import jakarta.annotation.Nullable;
                import st.orm.GenerateMetamodel;

                @GenerateMetamodel
                public record Owner(String name, Address address, @Nullable Address previousAddress) {}

                record Address(String street, String city) {}
                """);
        assertTrue(compilation.success(), compilation.errors());
        assertTrue(compilation.generated("Address$Metamodel.java"),
                "expected a metamodel for the referenced record");
        assertTrue(compilation.generated("Address$NullableMetamodel.java"),
                "expected a nullable-chain metamodel for the referenced record");
        String ownerMetamodel = compilation.generatedSource("Owner$Metamodel.java");
        assertTrue(ownerMetamodel.contains("Address$Metamodel<T> address"),
                "a non-null field selects the base child metamodel:\n" + ownerMetamodel);
        assertTrue(ownerMetamodel.contains("Address$NullableMetamodel<T> previousAddress"),
                "a nullable field selects the nullable-chain child metamodel:\n" + ownerMetamodel);
        String ownerNullableMetamodel = compilation.generatedSource("Owner$NullableMetamodel.java");
        assertTrue(ownerNullableMetamodel.contains("Address$NullableMetamodel<T> address"),
                "inside a nullable chain every child is the nullable-chain variant:\n" + ownerNullableMetamodel);
        assertTrue(Files.exists(compilation.classes().resolve("Owner$NullableMetamodel.class")),
                "expected the generated metamodels to compile");
    }

    @Test
    void interfaceSelectsChildMetamodelByForeignKeyNullability() throws Exception {
        Compilation compilation = compile("Owner.java", """
                import jakarta.annotation.Nullable;
                import st.orm.Entity;
                import st.orm.FK;
                import st.orm.PK;

                public record Owner(@PK Integer id, @FK City city, @Nullable @FK City previousCity)
                        implements Entity<Integer> {}

                record City(@PK Integer id, String name) implements Entity<Integer> {}
                """);
        assertTrue(compilation.success(), compilation.errors());
        String ownerInterface = compilation.generatedSource("Owner_.java");
        assertTrue(ownerInterface.contains("City$Metamodel<Owner> city"),
                "a non-null foreign key reads as the base child metamodel:\n" + ownerInterface);
        assertTrue(ownerInterface.contains("City$NullableMetamodel<Owner> previousCity"),
                "a nullable foreign key reads as the nullable-chain child metamodel:\n" + ownerInterface);
        assertTrue(Files.exists(compilation.classes().resolve("Owner_.class")),
                "expected the generated metamodel interface to compile");
    }

    @Test
    void annotatesGeneratedNullableReturnsWhenJspecifyIsOnTheClassPath() throws Exception {
        Compilation compilation = compile("Owner.java", """
                import st.orm.Entity;
                import st.orm.FK;
                import st.orm.PK;
                import st.orm.Ref;

                public record Owner(@PK Integer id, @FK Ref<City> city) implements Entity<Integer> {}

                record City(@PK Integer id, String name) implements Entity<Integer> {}
                """);
        assertTrue(compilation.success(), compilation.errors());
        String refMetamodel = compilation.generatedSource("City$RefMetamodel.java");
        assertTrue(refMetamodel.contains("st.orm.@org.jspecify.annotations.Nullable Ref<City> getValue(T record)"),
                "getValue returns null when the foreign key is null; with JSpecify available the generated"
                        + " override must say so:\n" + refMetamodel);
        String ownerMetamodel = compilation.generatedSource("Owner$Metamodel.java");
        assertTrue(ownerMetamodel.contains("@org.jspecify.annotations.Nullable Integer getValue(T record)"),
                "field metamodel getValue overrides return null when the owner chain is null:\n" + ownerMetamodel);
        assertTrue(Files.exists(compilation.classes().resolve("Owner$Metamodel.class")),
                "expected the annotated generated metamodels to compile");
    }

    @Test
    void generatedCodeCompilesWithoutJspecifyOnTheClassPath() throws Exception {
        Compilation compilation = compile("Owner.java", """
                import st.orm.Entity;
                import st.orm.FK;
                import st.orm.PK;
                import st.orm.Ref;

                public record Owner(@PK Integer id, @FK Ref<City> city) implements Entity<Integer> {}

                record City(@PK Integer id, String name) implements Entity<Integer> {}
                """,
                compiledFoundationClasses(tempDir).toString(), null);
        assertTrue(compilation.success(), compilation.errors());
        String ownerMetamodel = compilation.generatedSource("Owner$Metamodel.java");
        assertFalse(ownerMetamodel.contains("jspecify"),
                "without JSpecify on the class path generated code must not reference it:\n" + ownerMetamodel);
        assertTrue(Files.exists(compilation.classes().resolve("Owner$Metamodel.class")),
                "generated metamodels must compile against foundation bytecode with no annotation library present");
    }

    @Test
    void unwrapsRefFieldCarryingTypeUseNullable() throws Exception {
        Compilation compilation = compile("Owner.java", """
                import org.jspecify.annotations.Nullable;
                import st.orm.Entity;
                import st.orm.FK;
                import st.orm.PK;
                import st.orm.Ref;

                public record Owner(@PK Integer id, @Nullable @FK Ref<City> previousCity)
                        implements Entity<Integer> {}

                record City(@PK Integer id, String name) implements Entity<Integer> {}
                """);
        assertTrue(compilation.success(), compilation.errors());
        String ownerMetamodel = compilation.generatedSource("Owner$Metamodel.java");
        assertTrue(ownerMetamodel.contains("City$RefMetamodel<T> previousCity"),
                "a type-use @Nullable renders inside the Ref type's name and must not defeat the unwrap:\n" + ownerMetamodel);
        assertTrue(Files.exists(compilation.classes().resolve("Owner$Metamodel.class")),
                "expected the generated metamodels to compile");
    }

    @Test
    void generatesNullableChainVariantForSealedInterfaces() throws Exception {
        Compilation compilation = compile("Shipment.java", """
                import st.orm.Data;

                public sealed interface Shipment extends Data permits Parcel {
                    String code();
                }

                record Parcel(String code) implements Shipment {}
                """);
        assertTrue(compilation.success(), compilation.errors());
        assertTrue(compilation.generated("Shipment$Metamodel.java"),
                "expected a metamodel for the sealed Data interface");
        assertTrue(compilation.generated("Shipment$NullableMetamodel.java"),
                "expected a nullable-chain metamodel for the sealed Data interface");
        assertTrue(Files.exists(compilation.classes().resolve("Shipment$NullableMetamodel.class")),
                "expected the generated nullable-chain metamodel to compile");
    }

    @Test
    void uniqueKeyOfASealedInterfaceIsAsNullableAsInItsSubtype() throws Exception {
        Compilation compilation = compile("Shipment.java", """
                import org.jspecify.annotations.Nullable;
                import st.orm.Data;
                import st.orm.UK;

                public sealed interface Shipment extends Data permits Parcel {
                    String code();
                    @Nullable String label();
                    @Nullable String note();
                }

                record Parcel(@UK String code, @UK @Nullable String label,
                              @UK(nullsDistinct = false) @Nullable String note) implements Shipment {}
                """);
        assertTrue(compilation.success(), compilation.errors());
        String metamodel = Files.readString(compilation.generatedSources().resolve("Shipment$Metamodel.java"));
        assertTrue(metamodel.contains("fieldBase + \"code\", false, this, true, false)"), metamodel);
        assertTrue(metamodel.contains("fieldBase + \"label\", false, this, true, true)"), metamodel);
        assertTrue(metamodel.contains("fieldBase + \"note\", false, this, true, false)"), metamodel);
    }

    @Test
    void indexesSealedDataInterfacesWithTheirSubtypes() throws Exception {
        Compilation compilation = compile("Shipment.java", """
                import st.orm.Data;

                public sealed interface Shipment extends Data permits Parcel {
                    String code();
                }

                record Parcel(String code) implements Shipment {}
                """);
        assertTrue(compilation.success(), compilation.errors());
        String index = Files.readString(compilation.classes().resolve("META-INF/storm/st.orm.Data.idx"));
        assertTrue(index.contains("Shipment\n"), "expected the sealed Data interface in the index:\n" + index);
        assertTrue(index.contains("Parcel\n"), "expected the subtype in the index:\n" + index);
    }

    @Test
    void indexesRepositoryInterfacesButNotTheClassesThatImplementThem() throws Exception {
        Path repository = tempDir.resolve("sourcepath/st/orm/repository/Repository.java");
        Files.createDirectories(repository.getParent());
        Files.writeString(repository, "package st.orm.repository;\n\npublic interface Repository {}\n");
        Compilation compilation = compile("OwnerRepository.java", """
                import st.orm.repository.Repository;

                public interface OwnerRepository extends Repository {}

                class OwnerRepositoryImpl implements OwnerRepository {}
                """);
        assertTrue(compilation.success(), compilation.errors());
        String index = Files.readString(compilation.classes().resolve("META-INF/storm/st.orm.repository.Repository.idx"));
        assertTrue(index.contains("OwnerRepository\n"), "expected the repository interface in the index:\n" + index);
        assertFalse(index.contains("OwnerRepositoryImpl"), "a class implementing a repository is no repository:\n" + index);
    }

    @Test
    void indexesTheRecordsAnnotatedGenerateMetamodelOutsideTheEntityGraph() throws Exception {
        Compilation compilation = compile("OwnerPetCount.java", """
                import st.orm.Entity;
                import st.orm.GenerateMetamodel;
                import st.orm.PK;

                @GenerateMetamodel
                public record OwnerPetCount(int ownerId, long pets) {}

                @GenerateMetamodel
                record Owner(@PK Integer id, String name) implements Entity<Integer> {}
                """);
        assertTrue(compilation.success(), compilation.errors());
        String index = Files.readString(compilation.classes().resolve("META-INF/storm/st.orm.GenerateMetamodel.idx"));
        assertEquals("OwnerPetCount\n", index,
                "expected the result record alone in the index: a Data type is listed in the Data index only");
        String dataIndex = Files.readString(compilation.classes().resolve("META-INF/storm/st.orm.Data.idx"));
        assertTrue(dataIndex.contains("Owner\n"), "expected the entity in the Data index:\n" + dataIndex);
    }

    @Test
    void uniqueForeignKeyIsAKey() throws Exception {
        Compilation compilation = compile("Capital.java", """
                import jakarta.annotation.Nullable;
                import st.orm.Entity;
                import st.orm.FK;
                import st.orm.PK;
                import st.orm.UK;

                public record Capital(@PK Integer id,
                                      @UK @FK Country country,
                                      @FK Country region,
                                      @SuppressWarnings("storm.nullable-unique-key") @Nullable @UK @FK Country former)
                        implements Entity<Integer> {}

                record Country(@PK Integer id, String name) implements Entity<Integer> {}
                """);
        assertTrue(compilation.success(), compilation.errors());
        String capitalInterface = compilation.generatedSource("Capital_.java");
        assertTrue(capitalInterface.contains("Country$Metamodel.Unique<Capital> country"),
                "a unique foreign key reads as the key variant:\n" + capitalInterface);
        assertTrue(capitalInterface.contains("Country$Metamodel<Capital> region"),
                "a foreign key that is not unique is not a key:\n" + capitalInterface);
        assertTrue(capitalInterface.contains("Country$NullableMetamodel.Unique<Capital> former"),
                "a nullable unique foreign key reads as the key variant of the nullable chain:\n" + capitalInterface);
        String capitalMetamodel = compilation.generatedSource("Capital$Metamodel.java");
        assertTrue(capitalMetamodel.contains("new Country$Metamodel.Unique<>(subPath, fieldBase + \"country\""),
                "the unique foreign key is initialized as the key variant:\n" + capitalMetamodel);
        String countryMetamodel = compilation.generatedSource("Country$Metamodel.java");
        assertTrue(countryMetamodel.contains("public static final class Unique<T extends st.orm.Data> extends Country$Metamodel<T>"),
                "the metamodel of an entity carries its key variant:\n" + countryMetamodel);
        assertTrue(compilation.warnings().stream().noneMatch(warning -> warning.contains("Unique key field 'former'")),
                "the suppressed nullable unique foreign key reports nothing:\n" + compilation.warnings());
        assertTrue(Files.exists(compilation.classes().resolve("Capital_.class")),
                "expected the generated metamodels to compile");
    }

    @Test
    void reportsNullableUniqueForeignKeyOnce() throws Exception {
        Compilation compilation = compile("Capital.java", """
                import jakarta.annotation.Nullable;
                import st.orm.Entity;
                import st.orm.FK;
                import st.orm.PK;
                import st.orm.UK;

                public record Capital(@PK Integer id, @Nullable @UK @FK Country country) implements Entity<Integer> {}

                record Country(@PK Integer id, String name) implements Entity<Integer> {}
                """);
        assertTrue(compilation.success(), compilation.errors());
        long warnings = compilation.warnings().stream()
                .filter(warning -> warning.contains("Unique key field 'country'"))
                .count();
        assertEquals(1, warnings, "both chain variants walk the field; the warning must print once:\n"
                + compilation.warnings());
    }

    @Test
    void uniqueForeignKeyOfASealedEntityIsAKey() throws Exception {
        Compilation compilation = compile("Pet.java", """
                import st.orm.Entity;
                import st.orm.FK;
                import st.orm.PK;
                import st.orm.UK;

                public sealed interface Pet extends Entity<Integer> permits Cat, Dog {
                    Owner owner();
                }

                record Cat(@PK Integer id, @UK @FK Owner owner) implements Pet {}

                record Dog(@PK Integer id, @UK @FK Owner owner) implements Pet {}

                record Owner(@PK Integer id, String name) implements Entity<Integer> {}
                """);
        assertTrue(compilation.success(), compilation.errors());
        String petInterface = compilation.generatedSource("Pet_.java");
        assertTrue(petInterface.contains("Owner$Metamodel.Unique<Pet> owner"),
                "a unique foreign key of the subtypes reads as the key variant:\n" + petInterface);
        String petMetamodel = compilation.generatedSource("Pet$Metamodel.java");
        assertTrue(petMetamodel.contains("new Owner$Metamodel.Unique<>("),
                "the unique foreign key is initialized as the key variant:\n" + petMetamodel);
        assertTrue(Files.exists(compilation.classes().resolve("Pet_.class")),
                "expected the generated metamodels to compile");
    }

    @Test
    void reportsUniqueKeyNullabilityWarningOncePerRecord() throws Exception {
        Compilation compilation = compile("Account.java", """
                import jakarta.annotation.Nullable;
                import st.orm.Entity;
                import st.orm.PK;
                import st.orm.UK;

                public record Account(@PK Integer id, @UK @Nullable String email) implements Entity<Integer> {}
                """);
        assertTrue(compilation.success(), compilation.errors());
        long emailWarnings = compilation.warnings().stream()
                .filter(warning -> warning.contains("Unique key field 'email'"))
                .count();
        assertEquals(1, emailWarnings,
                "both chain variants walk the field; the warning must print once:\n" + compilation.warnings());
    }

    @Test
    void suppressesUniqueKeyNullabilityWarningOnTheField() throws Exception {
        Compilation compilation = compile("Account.java", """
                import jakarta.annotation.Nullable;
                import st.orm.Entity;
                import st.orm.PK;
                import st.orm.UK;

                public record Account(
                        @PK Integer id,
                        @UK @Nullable @SuppressWarnings("storm.nullable-unique-key") String email
                ) implements Entity<Integer> {}
                """);
        assertTrue(compilation.success(), compilation.errors());
        assertTrue(compilation.warnings().stream().noneMatch(warning -> warning.contains("Unique key field")),
                "the suppressed field must not warn:\n" + compilation.warnings());
    }

    @Test
    void suppressesUniqueKeyNullabilityWarningOnTheRecord() throws Exception {
        Compilation compilation = compile("Account.java", """
                import jakarta.annotation.Nullable;
                import st.orm.Entity;
                import st.orm.PK;
                import st.orm.UK;

                @SuppressWarnings("storm.nullable-unique-key")
                public record Account(@PK Integer id, @UK @Nullable String email) implements Entity<Integer> {}
                """);
        assertTrue(compilation.success(), compilation.errors());
        assertTrue(compilation.warnings().stream().noneMatch(warning -> warning.contains("Unique key field")),
                "the suppressed record must not warn:\n" + compilation.warnings());
    }

    /** A key of more than one column can hold a null where a record inside it does. */
    @Test
    void reportsUniqueKeyWithANullableColumnInANestedRecord() throws Exception {
        Compilation compilation = compile("Owner.java", """
                import org.jspecify.annotations.Nullable;
                import st.orm.Entity;
                import st.orm.PK;
                import st.orm.UK;

                public record Owner(@PK Integer id, @UK Contact contact, @UK Contact.Phone phone)
                        implements Entity<Integer> {}

                record Contact(String name, Phone phone, Address address) {
                    record Phone(String number) {}
                    record Address(String street, @Nullable String unit) {}
                }
                """);
        assertTrue(compilation.success(), compilation.errors());
        assertEquals(1, compilation.warnings().stream().filter(warning -> warning.contains("Unique key field")).count(),
                "only the contact has a column that can be null:\n" + compilation.warnings());
        assertTrue(compilation.warnings().stream().anyMatch(warning -> warning.contains("Unique key field 'contact'")));
    }

    @Test
    void registersProcessorsForGradleIncrementalProcessing() throws IOException {
        var descriptor = MetamodelProcessor.class.getResource("/META-INF/gradle/incremental.annotation.processors");
        assertNotNull(descriptor, "expected the Gradle incremental annotation processing descriptor");
        String content;
        try (var stream = descriptor.openStream()) {
            content = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
        assertTrue(content.contains(MetamodelProcessor.class.getName() + ",aggregating"), content);
        assertTrue(content.contains(TypeIndexProcessor.class.getName() + ",aggregating"), content);
    }

    @Test
    void rejectsNonRefForeignKeyCycleBetweenEntities() throws Exception {
        Compilation compilation = compile("Owner.java", """
                import st.orm.Entity;
                import st.orm.FK;
                import st.orm.PK;

                public record Owner(@PK Integer id, @FK Pet pet) implements Entity<Integer> {}

                record Pet(@PK Integer id, @FK Owner owner) implements Entity<Integer> {}
                """);
        assertFalse(compilation.success(),
                "the generated metamodels would construct each other until the stack overflows, so the cycle "
                + "must be rejected at generation time");
        assertTrue(compilation.errors().contains("Cycle of non-Ref foreign keys: Owner -> Pet -> Owner")
                        || compilation.errors().contains("Cycle of non-Ref foreign keys: Pet -> Owner -> Pet"),
                compilation.errors());
        assertTrue(compilation.errors().contains("Mark one of the foreign keys as Ref"), compilation.errors());
        assertEquals(1, compilation.errors().split("Cycle of non-Ref foreign keys", -1).length - 1,
                "the cycle must be reported once:\n" + compilation.errors());
    }

    @Test
    void rejectsSelfReferencingNonRefForeignKey() throws Exception {
        Compilation compilation = compile("Employee.java", """
                import st.orm.Entity;
                import st.orm.FK;
                import st.orm.PK;

                public record Employee(@PK Integer id, @FK Employee manager) implements Entity<Integer> {}
                """);
        assertFalse(compilation.success(),
                "a self-referencing non-Ref foreign key must be rejected at generation time");
        assertTrue(compilation.errors().contains("Cycle of non-Ref foreign keys: Employee -> Employee"),
                compilation.errors());
    }

    @Test
    void acceptsForeignKeyCycleThroughRefBoundary() throws Exception {
        Compilation compilation = compile("Owner.java", """
                import st.orm.Entity;
                import st.orm.FK;
                import st.orm.PK;
                import st.orm.Ref;

                public record Owner(@PK Integer id, @FK Pet pet) implements Entity<Integer> {}

                record Pet(@PK Integer id, @FK Ref<Owner> owner) implements Entity<Integer> {}
                """);
        assertTrue(compilation.success(), compilation.errors());
        assertTrue(compilation.generated("Owner$Metamodel.java"),
                "a cycle through a Ref boundary is loadable and generates as usual");
        assertTrue(compilation.generated("Pet$Metamodel.java"),
                "a cycle through a Ref boundary is loadable and generates as usual");
    }

    @Test
    void acceptsDeepForeignKeyChainClosedByRefBoundary() throws Exception {
        Compilation compilation = compile("Country.java", """
                import st.orm.Entity;
                import st.orm.FK;
                import st.orm.PK;
                import st.orm.Ref;

                public record Country(@PK Integer id, @FK Region region) implements Entity<Integer> {}

                record Region(@PK Integer id, @FK City city) implements Entity<Integer> {}

                record City(@PK Integer id, @FK Ref<Country> country) implements Entity<Integer> {}
                """);
        assertTrue(compilation.success(), compilation.errors());
        assertTrue(compilation.generated("City$Metamodel.java"),
                "the chain closed by a Ref at depth three generates as usual");
        assertTrue(compilation.generated("Country$RefMetamodel.java"),
                "the Ref boundary generates a reference metamodel");
        assertTrue(compilation.generated("Region$NavigableMetamodel.java"),
                "navigation beyond the Ref boundary reaches the deeper graph");
    }

    @Test
    void generatesThrowingFieldsForRepeatedQueryColumns() throws Exception {
        Compilation compilation = compile("Movie.java", """
                import st.orm.Entity;
                import st.orm.FK;
                import st.orm.PK;
                import st.orm.QueryColumn;
                import st.orm.Ref;

                @QueryColumn(field = "titleFolded", type = String.class)
                @QueryColumn(field = "releaseYear", type = int.class)
                public record Movie(@PK Integer id, String title) implements Entity<Integer> {}

                record Credit(@PK Integer id, @FK Ref<Movie> movie) implements Entity<Integer> {}
                """);
        assertTrue(compilation.success(), compilation.errors());
        String movieInterface = compilation.generatedSource("Movie_.java");
        assertTrue(movieInterface.contains("""
                    /** Represents the {@code titleFolded} query column of {@link Movie}. */
                    AbstractMetamodel<Movie, java.lang.String, java.lang.String> titleFolded = \
                Movie$Metamodel.<Movie>instance().titleFolded;"""),
                "expected the query column in the metamodel interface:\n" + movieInterface);
        assertTrue(movieInterface.contains("AbstractMetamodel<Movie, java.lang.Integer, java.lang.Integer> releaseYear"),
                "a primitive query column type renders boxed:\n" + movieInterface);
        assertTrue(movieInterface.indexOf(" title ") < movieInterface.indexOf("titleFolded")
                        && movieInterface.indexOf("titleFolded") < movieInterface.indexOf("releaseYear"),
                "query columns follow the components in declaration order:\n" + movieInterface);
        String movieMetamodel = compilation.generatedSource("Movie$Metamodel.java");
        assertTrue(movieMetamodel.contains(
                        "public final AbstractMetamodel<T, java.lang.String, java.lang.String> titleFolded;"),
                "expected the query column field in the metamodel class:\n" + movieMetamodel);
        assertTrue(movieMetamodel.contains("""
                        this.titleFolded = new AbstractMetamodel<T, java.lang.String, java.lang.String>(\
                java.lang.String.class, subPath, fieldBase + "titleFolded", false, this) {
                            @Override public java.lang.@org.jspecify.annotations.Nullable String getValue(T record) { \
                throw new UnsupportedOperationException("Movie.titleFolded is a query column; a record holds no value for it."); }
                            @Override public boolean isIdentical(T a, T b) { \
                throw new UnsupportedOperationException("Movie.titleFolded is a query column; a record holds no value for it."); }
                            @Override public boolean isSame(T a, T b) { \
                throw new UnsupportedOperationException("Movie.titleFolded is a query column; a record holds no value for it."); }
                        };"""),
                "a record holds no value for a query column, so its value methods throw:\n" + movieMetamodel);
        String movieNullableMetamodel = compilation.generatedSource("Movie$NullableMetamodel.java");
        assertTrue(movieNullableMetamodel.contains(
                        "public final AbstractMetamodel<T, java.lang.Integer, java.lang.Integer> releaseYear;"),
                "the nullable-chain variant carries the query columns too:\n" + movieNullableMetamodel);
        String movieRefMetamodel = compilation.generatedSource("Movie$RefMetamodel.java");
        assertTrue(movieRefMetamodel.contains("""
                        this.titleFolded = new st.orm.AbstractNavigableMetamodel<T, java.lang.String>(\
                java.lang.String.class, subPath, fieldBase + "titleFolded", false, this) {};"""),
                "a query column is reachable beyond a reference:\n" + movieRefMetamodel);
        assertTrue(Files.exists(compilation.classes().resolve("Movie_.class"))
                        && Files.exists(compilation.classes().resolve("Movie$NullableMetamodel.class"))
                        && Files.exists(compilation.classes().resolve("Movie$RefMetamodel.class")),
                "expected the generated metamodels to compile");
    }

    @Test
    void generatesQueryColumnsFromTheContainer() throws Exception {
        Compilation compilation = compile("Movie.java", """
                import st.orm.Entity;
                import st.orm.PK;
                import st.orm.QueryColumn;
                import st.orm.QueryColumns;

                @QueryColumns({
                        @QueryColumn(field = "titleFolded", type = String.class),
                        @QueryColumn(field = "releaseYear", type = int.class)
                })
                public record Movie(@PK Integer id, String title) implements Entity<Integer> {}
                """);
        assertTrue(compilation.success(), compilation.errors());
        String movieInterface = compilation.generatedSource("Movie_.java");
        assertTrue(movieInterface.contains("AbstractMetamodel<Movie, java.lang.String, java.lang.String> titleFolded"),
                "expected the first contained query column in the interface:\n" + movieInterface);
        assertTrue(movieInterface.contains("AbstractMetamodel<Movie, java.lang.Integer, java.lang.Integer> releaseYear"),
                "expected the second contained query column in the interface:\n" + movieInterface);
        String movieMetamodel = compilation.generatedSource("Movie$Metamodel.java");
        assertTrue(movieMetamodel.contains(
                        "throw new UnsupportedOperationException(\"Movie.releaseYear is a query column; a record holds no value for it.\");"),
                "expected throwing value methods for the contained query columns:\n" + movieMetamodel);
        assertTrue(Files.exists(compilation.classes().resolve("Movie$Metamodel.class")),
                "expected the generated metamodel to compile");
    }

    @Test
    void rendersANullableQueryColumnAsANullableComponent() throws Exception {
        Compilation compilation = compile("Movie.java", """
                import org.jspecify.annotations.Nullable;
                import st.orm.Entity;
                import st.orm.PK;
                import st.orm.QueryColumn;

                @QueryColumn(field = "titleFolded", type = String.class, nullable = true)
                public record Movie(@PK Integer id, @Nullable String title) implements Entity<Integer> {}
                """);
        assertTrue(compilation.success(), compilation.errors());
        String movieInterface = compilation.generatedSource("Movie_.java");
        // A component's value type carries no nullability annotation; a query column's follows it.
        assertTrue(movieInterface.contains("AbstractMetamodel<Movie, java.lang.String, java.lang.String> title "),
                "a nullable component carries a plain value type:\n" + movieInterface);
        assertTrue(movieInterface.contains("AbstractMetamodel<Movie, java.lang.String, java.lang.String> titleFolded"),
                "a nullable query column carries the value type a nullable component carries:\n" + movieInterface);
        String movieMetamodel = compilation.generatedSource("Movie$Metamodel.java");
        assertTrue(movieMetamodel.contains("public final AbstractMetamodel<T, java.lang.String, java.lang.String> titleFolded;"),
                "a nullable query column carries the value type a nullable component carries:\n" + movieMetamodel);
        assertTrue(Files.exists(compilation.classes().resolve("Movie_.class")),
                "expected the generated metamodels to compile");
    }

    @Test
    void rejectsADuplicateQueryColumnField() throws Exception {
        Compilation compilation = compile("Movie.java", """
                import st.orm.Entity;
                import st.orm.PK;
                import st.orm.QueryColumn;

                @QueryColumn(field = "titleFolded", type = String.class)
                @QueryColumn(field = "titleFolded", type = String.class)
                public record Movie(@PK Integer id, String title) implements Entity<Integer> {}
                """);
        assertFalse(compilation.success(), "a query column field declared twice must fail compilation");
        assertTrue(compilation.errors().contains("Query column field 'titleFolded' is declared more than once on Movie."),
                compilation.errors());
    }

    @Test
    void rejectsAQueryColumnFieldNamedLikeAComponent() throws Exception {
        Compilation compilation = compile("Movie.java", """
                import st.orm.Entity;
                import st.orm.PK;
                import st.orm.QueryColumn;

                @QueryColumn(field = "title", type = String.class)
                public record Movie(@PK Integer id, String title) implements Entity<Integer> {}
                """);
        assertFalse(compilation.success(), "a query column named like a component must fail compilation");
        assertTrue(compilation.errors().contains("Query column field 'title' on Movie has the name of a record component."),
                compilation.errors());
    }

    @Test
    void rejectsAnEmptyQueryColumnField() throws Exception {
        Compilation compilation = compile("Movie.java", """
                import st.orm.Entity;
                import st.orm.PK;
                import st.orm.QueryColumn;

                @QueryColumn(field = "", type = String.class)
                public record Movie(@PK Integer id, String title) implements Entity<Integer> {}
                """);
        assertFalse(compilation.success(), "a query column with an empty field must fail compilation");
        assertTrue(compilation.errors().contains("Query column on Movie declares an empty field."),
                compilation.errors());
    }

    @Test
    void ignoresPlainRecordWithoutAnnotation() throws Exception {
        Compilation compilation = compile("CityStats.java", """
                public record CityStats(String name, int inhabitants) {}
                """);
        assertTrue(compilation.success(), compilation.errors());
        assertFalse(compilation.generated("CityStats$Metamodel.java"),
                "a plain record without @GenerateMetamodel should not get a metamodel");
        assertFalse(compilation.generated("CityStats$Instantiator.java"),
                "a plain record without @GenerateMetamodel should not get an instantiator");
    }

    /**
     * The runtime checks build {@code @GenerateMetamodel} records: their {@code _} interface carries only the builder,
     * where the interface of a {@code Data} record also holds metamodel constants that need storm-core to initialize.
     */
    private static final String BUILDER_MODEL = """
            import jakarta.annotation.Nullable;
            import st.orm.Entity;
            import st.orm.FK;
            import st.orm.GenerateMetamodel;
            import st.orm.GenerationStrategy;
            import st.orm.PK;
            import st.orm.Version;

            record Owner(@PK Integer id, String firstName, String lastName) implements Entity<Integer> {}

            @GenerateMetamodel
            record OwnerRow(@PK Integer id,
                            String firstName,
                            String lastName,
                            Address address,
                            @Nullable String telephone,
                            @Version Integer version,
                            int visits) {}

            record Address(String street, String city) {}

            @GenerateMetamodel
            record SpecialtyRow(@PK(generation = GenerationStrategy.NONE) Integer id, String name) {}

            public class Usage {
                public static Owner entity() {
                    return Owner_.builder().firstName("Betty").lastName("Davis").build();
                }

                public static String create() {
                    return OwnerRow_.builder()
                            .firstName("Betty")
                            .lastName("Davis")
                            .address(Address_.builder().street("Main").city("Madison").build())
                            .build()
                            .toString();
                }

                public static String copy() {
                    OwnerRow owner = new OwnerRow(7, "Betty", "Davis", new Address("Main", "Madison"), "555", 3, 2);
                    return OwnerRow_.builder(owner).lastName("Smith").telephone(null).build().toString();
                }

                public static String missing() {
                    try {
                        return OwnerRow_.builder().firstName("Betty").build().toString();
                    } catch (IllegalStateException e) {
                        return e.getMessage();
                    }
                }

                public static String explicitNull() {
                    return OwnerRow_.builder().firstName(null).lastName("Davis")
                            .address(new Address("Main", "Madison")).build().toString();
                }

                public static String assignedKey() {
                    try {
                        return SpecialtyRow_.builder().name("Surgery").build().toString();
                    } catch (IllegalStateException e) {
                        return e.getMessage();
                    }
                }
            }
            """;

    private static final String REFERENCE_BUILDER_MODEL = """
            import jakarta.annotation.Nullable;
            import st.orm.Entity;
            import st.orm.GenerateMetamodel;
            import st.orm.PK;
            import st.orm.Projection;
            import st.orm.Ref;

            record Owner(@PK Long id, String name) implements Entity<Long> {}
            record OwnerView(@PK Integer id, String name) implements Projection<Integer> {}
            record Country(@PK(generation = st.orm.GenerationStrategy.NONE) String code) implements Entity<String> {}
            record SlotKey(int day, int hour) {}
            record Slot(@PK(generation = st.orm.GenerationStrategy.NONE) SlotKey id) implements Entity<SlotKey> {}

            @GenerateMetamodel
            record VisitRow(Ref<Owner> owner, @Nullable Ref<Owner> payer, Ref<Country> country, Ref<Slot> slot,
                            Ref<OwnerView> view) {}

            public class Usage {
                private static VisitRow visit() {
                    Long payer = 7L;
                    return VisitRow_.builder().owner(7).payer(payer).country("NL").slot(new SlotKey(1, 9)).view(3).build();
                }

                public static String keys() {
                    VisitRow visit = visit();
                    return show(visit.owner()) + " " + show(visit.payer()) + " " + show(visit.country()) + " "
                            + show(visit.slot()) + " " + show(visit.view());
                }

                public static String copy() {
                    VisitRow copy = VisitRow_.builder(visit())
                            .owner(Ref.of(Owner.class, 8L)).payer(new Owner(9L, "Betty")).build();
                    return show(copy.owner()) + " " + show(copy.payer());
                }

                public static String clear() {
                    Ref<Owner> noReference = null;
                    Owner noEntity = null;
                    Long noKey = null;
                    return VisitRow_.builder(visit()).payer(noReference).build().payer() + " "
                            + VisitRow_.builder(visit()).payer(noEntity).build().payer() + " "
                            + VisitRow_.builder(visit()).payer(noKey).build().payer();
                }

                public static String missing() {
                    try {
                        VisitRow_.builder().payer(7L).build();
                        return "built";
                    } catch (IllegalStateException e) {
                        return e.getMessage();
                    }
                }

                private static String show(Ref<?> ref) {
                    return "Ref<" + ref.type().getSimpleName() + ">[" + ref.id() + "]";
                }
            }
            """;

    @Test
    void dataRecordInterfaceCarriesTheBuilderNextToItsPaths() throws Exception {
        Compilation compilation = compile("Usage.java", BUILDER_MODEL);
        assertTrue(compilation.success(), compilation.errors());
        String ownerInterface = compilation.generatedSource("Owner_.java");
        assertTrue(ownerInterface.contains("extends Metamodel<Owner, Owner>"), ownerInterface);
        assertTrue(ownerInterface.contains("static Builder builder(Owner source)"), ownerInterface);
    }

    @Test
    void builderCreatesARecordWithoutTheGeneratedKey() throws Exception {
        Compilation compilation = compile("Usage.java", BUILDER_MODEL);
        assertTrue(compilation.success(), compilation.errors());
        assertEquals("OwnerRow[id=null, firstName=Betty, lastName=Davis, address=Address[street=Main, city=Madison], "
                + "telephone=null, version=null, visits=0]", invoke(compilation, "create"));
    }

    @Test
    void builderCopiesARecordWithSomeComponentsChanged() throws Exception {
        Compilation compilation = compile("Usage.java", BUILDER_MODEL);
        assertTrue(compilation.success(), compilation.errors());
        assertEquals("OwnerRow[id=7, firstName=Betty, lastName=Smith, address=Address[street=Main, city=Madison], "
                + "telephone=null, version=3, visits=2]", invoke(compilation, "copy"));
    }

    @Test
    void builderRefusesToBuildWithoutARequiredComponent() throws Exception {
        Compilation compilation = compile("Usage.java", BUILDER_MODEL);
        assertTrue(compilation.success(), compilation.errors());
        assertEquals("Cannot build OwnerRow: no value for lastName, address.", invoke(compilation, "missing"));
        assertEquals("Cannot build SpecialtyRow: no value for id.", invoke(compilation, "assignedKey"));
    }

    @Test
    void builderAcceptsAnExplicitNull() throws Exception {
        Compilation compilation = compile("Usage.java", BUILDER_MODEL);
        assertTrue(compilation.success(), compilation.errors());
        assertTrue(invoke(compilation, "explicitNull").startsWith("OwnerRow[id=null, firstName=null, lastName=Davis"));
    }

    @Test
    void builderTakesTheEntityOrItsKeyInPlaceOfAReference() throws Exception {
        Compilation compilation = compile("Usage.java", REFERENCE_BUILDER_MODEL);
        assertTrue(compilation.success(), compilation.errors());
        assertEquals("Ref<Owner>[7] Ref<Owner>[7] Ref<Country>[NL] Ref<Slot>[SlotKey[day=1, hour=9]] Ref<OwnerView>[3]",
                invoke(compilation, "keys"));
        assertEquals("Ref<Owner>[8] Ref<Owner>[9]", invoke(compilation, "copy"));
        assertEquals("null null null", invoke(compilation, "clear"));
        assertEquals("Cannot build VisitRow: no value for owner, country, slot, view.", invoke(compilation, "missing"));
    }

    @Test
    void builderTakesNoKeyWhenTheTargetDeclaresNone() throws Exception {
        Compilation compilation = compile("Usage.java", """
                import st.orm.Data;
                import st.orm.Entity;
                import st.orm.FK;
                import st.orm.GenerateMetamodel;
                import st.orm.PK;
                import st.orm.Projection;
                import st.orm.Ref;

                record Account(@PK Integer id) implements Entity<Integer> {}
                record Profile(@PK @FK Ref<Account> account) implements Entity<Ref<Account>> {}
                record Summary(String name) implements Projection<Void> {}
                record Plain(@PK Integer id) implements Data {}

                @GenerateMetamodel
                record Links(Ref<Profile> profile, Ref<Summary> summary, Ref<Plain> plain) {}
                """);
        assertTrue(compilation.success(), compilation.errors());
        String links = compilation.generatedSource("Links_.java");
        assertFalse(links.contains("Id)"), links);
        assertTrue(links.contains("public Builder profile(Profile profile)"), links);
        assertFalse(links.contains("public Builder summary(Summary summary)"), "a projection is not an entity:\n" + links);
    }

    @Test
    void builderTakesNoKeyWhenItsTypeIsPrivateToAnotherPackage() throws Exception {
        Compilation library = compile("Safe.java", """
                package vault;

                import st.orm.Entity;
                import st.orm.PK;

                public record Safe(@PK SafeKey id) implements Entity<SafeKey> {}

                record SafeKey(int value) {}
                """);
        assertTrue(library.success(), library.errors());
        Path libraryClasses = tempDir.resolve("library-classes");
        Files.move(library.classes(), libraryClasses);
        try (Stream<Path> generated = Files.walk(library.generatedSources())) {
            for (Path path : generated.sorted(Comparator.reverseOrder()).toList()) {
                Files.delete(path);
            }
        }
        Compilation application = compile("Shelf.java", """
                import st.orm.GenerateMetamodel;
                import st.orm.Ref;

                @GenerateMetamodel
                public record Shelf(Ref<vault.Safe> safe) {}
                """,
                jarOf(Nonnull.class) + File.pathSeparator
                        + jarOf(Nullable.class) + File.pathSeparator + libraryClasses,
                tempDir.resolve("sourcepath"));
        String shelf = application.generatedSource("Shelf_.java");
        assertFalse(shelf.contains("safeId"), shelf);
        assertTrue(shelf.contains("public Builder safe(vault.Safe safe)"), shelf);
        assertTrue(application.success(), application.errors());
    }

    @Test
    void nestedEntityMetamodelIsNestedInTheMetamodelOfItsEnclosingType() throws Exception {
        Compilation compilation = compile("Clinic.java", """
                import st.orm.Entity;
                import st.orm.FK;
                import st.orm.PK;
                import st.orm.Ref;

                public class Clinic {
                    public record Owner(@PK Integer id, String name) implements Entity<Integer> {}

                    public record Pet(@PK Integer id, String name, @FK Owner owner, @FK Ref<Vet> vet)
                            implements Entity<Integer> {}

                    public record Vet(@PK Integer id, String name) implements Entity<Integer> {}

                    private record Hidden(@PK Integer id) implements Entity<Integer> {}
                }

                class Ward {
                    public record Owner(@PK Integer id, String name) implements Entity<Integer> {}
                }
                """);
        assertTrue(compilation.success(), compilation.errors());
        String clinicInterface = compilation.generatedSource("Clinic_.java");
        assertTrue(clinicInterface.contains("public interface Clinic_ {"),
                "a plain class gets an interface that holds the nested ones:\n" + clinicInterface);
        assertTrue(clinicInterface.contains("    public interface Pet_ extends Metamodel<Clinic.Pet, Clinic.Pet>"),
                clinicInterface);
        assertTrue(clinicInterface.contains("Clinic$Owner$Metamodel<Clinic.Pet> owner"), clinicInterface);
        assertTrue(clinicInterface.contains("Clinic$Vet$RefMetamodel<Clinic.Pet> vet"), clinicInterface);
        assertTrue(clinicInterface.contains("static Builder builder()"), clinicInterface);
        assertFalse(clinicInterface.contains("Hidden"), "a private record gets no metamodel:\n" + clinicInterface);
        assertTrue(compilation.generated("Clinic$Pet$Instantiator.java"), "a nested record gets an instantiator");
        assertTrue(compilation.generatedSource("Ward_.java").contains("public interface Owner_"),
                "two nested records of the same name stay apart");
        String index = Files.readString(compilation.classes().resolve("META-INF/storm/st.orm.Data.idx"));
        assertTrue(index.contains("Clinic$Pet\n"), "a nested entity is indexed by its binary name:\n" + index);
        assertTrue(index.contains("Clinic$Hidden\n"), "a private nested entity is indexed too:\n" + index);
        assertTrue(Files.exists(compilation.classes().resolve("Clinic_$Pet_.class")),
                "expected the generated metamodels to compile");
    }

    @Test
    void sealedInterfaceWithNestedSubtypesGetsMetamodels() throws Exception {
        Compilation compilation = compile("Pet.java", """
                import st.orm.Entity;
                import st.orm.PK;

                public sealed interface Pet extends Entity<Integer> {
                    String name();

                    record Cat(@PK Integer id, String name, boolean indoor) implements Pet {}

                    record Dog(@PK Integer id, String name, int weight) implements Pet {}
                }
                """);
        assertTrue(compilation.success(), compilation.errors());
        String petInterface = compilation.generatedSource("Pet_.java");
        assertTrue(petInterface.contains("public interface Pet_ extends Metamodel<Pet, Pet>"), petInterface);
        assertTrue(petInterface.contains("    public interface Cat_ extends Metamodel<Pet.Cat, Pet.Cat>"), petInterface);
        assertTrue(Files.exists(compilation.classes().resolve("Pet_$Dog_.class")),
                "expected the generated metamodels to compile");
    }

    @Test
    void referencedTypeFromAnotherModuleKeepsTheMetamodelThatModuleGenerated() throws Exception {
        Compilation library = compile("Clinic.java", """
                import st.orm.Entity;
                import st.orm.FK;
                import st.orm.PK;
                import st.orm.Ref;

                public class Clinic {
                    public record Vet(@PK Integer id, String name) implements Entity<Integer> {}

                    public record Room(@PK Integer id, @FK Ref<Vet> vet) implements Entity<Integer> {}
                }
                """);
        assertTrue(library.success(), library.errors());
        assertTrue(library.generated("Clinic$Vet$Metamodel.java"));
        assertTrue(library.generated("Clinic$Vet$NavigableMetamodel.java"));
        Path libraryClasses = tempDir.resolve("library-classes");
        Files.move(library.classes(), libraryClasses);
        try (Stream<Path> generated = Files.walk(library.generatedSources())) {
            for (Path path : generated.sorted(Comparator.reverseOrder()).toList()) {
                Files.delete(path);
            }
        }
        Compilation application = compile("Visit.java", """
                import st.orm.Entity;
                import st.orm.FK;
                import st.orm.PK;
                import st.orm.Ref;

                public record Visit(@PK Integer id, @FK Clinic.Vet vet) implements Entity<Integer> {}

                record Invoice(@PK Integer id, @FK Ref<Visit> visit) implements Entity<Integer> {}
                """,
                jarOf(Nonnull.class) + File.pathSeparator
                        + jarOf(Nullable.class) + File.pathSeparator + libraryClasses,
                tempDir.resolve("sourcepath"));
        assertTrue(application.success(), application.errors());
        assertFalse(application.generated("Clinic$Vet$Metamodel.java"),
                "the metamodel of a type from another module is that module's");
        assertFalse(application.generated("Clinic$Vet$NavigableMetamodel.java"),
                "the navigation metamodel of a type from another module is that module's");
        assertTrue(application.generatedSource("Visit$Metamodel.java").contains("Clinic$Vet$Metamodel<T> vet"));
        assertTrue(application.generatedSource("Visit$NavigableMetamodel.java")
                .contains("Clinic$Vet$NavigableMetamodel<T> vet"));
    }

    private static String invoke(Compilation compilation, String method) throws Exception {
        try (URLClassLoader loader = new URLClassLoader(new URL[] {compilation.classes().toUri().toURL()},
                MetamodelProcessorTest.class.getClassLoader())) {
            Method usage = loader.loadClass("Usage").getMethod(method);
            return (String) usage.invoke(null);
        }
    }

    private Compilation compile(String fileName, String source) throws IOException, URISyntaxException {
        Path sourcePath = Files.createDirectories(tempDir.resolve("sourcepath"));
        copyFoundationSources(sourcePath);
        return compile(fileName, source,
                jarOf(Nonnull.class) + File.pathSeparator
                        + jarOf(Nullable.class),
                sourcePath);
    }

    private Compilation compile(String fileName, String source, String classPath, Path sourcePath)
            throws IOException, URISyntaxException {
        Path fixtureDir = Files.createDirectories(tempDir.resolve("fixtures"));
        Path generatedSources = Files.createDirectories(tempDir.resolve("generated"));
        Path classes = Files.createDirectories(tempDir.resolve("classes"));
        Path fixture = fixtureDir.resolve(fileName);
        Files.writeString(fixture, source);
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        DiagnosticCollector<JavaFileObject> diagnostics = new DiagnosticCollector<>();
        try (StandardJavaFileManager fileManager = compiler.getStandardFileManager(diagnostics, null, StandardCharsets.UTF_8)) {
            List<String> options = new ArrayList<>(List.of(
                    "-d", classes.toString(),
                    "-s", generatedSources.toString(),
                    "-classpath", classPath));
            if (sourcePath != null) {
                options.addAll(List.of("-sourcepath", sourcePath.toString(), "-implicit:class"));
            }
            JavaCompiler.CompilationTask task = compiler.getTask(null, fileManager, diagnostics, options, null,
                    fileManager.getJavaFileObjectsFromPaths(List.of(fixture)));
            task.setProcessors(List.of(new MetamodelProcessor(), new TypeIndexProcessor()));
            boolean success = task.call();
            String errors = diagnostics.getDiagnostics().stream()
                    .filter(diagnostic -> diagnostic.getKind() == Diagnostic.Kind.ERROR)
                    .map(Object::toString)
                    .collect(joining("\n"));
            List<String> warnings = diagnostics.getDiagnostics().stream()
                    .filter(diagnostic -> diagnostic.getKind() == Diagnostic.Kind.WARNING
                            || diagnostic.getKind() == Diagnostic.Kind.MANDATORY_WARNING)
                    .map(Object::toString)
                    .toList();
            return new Compilation(success, errors, warnings, generatedSources, classes);
        }
    }

    /**
     * Copies the storm-foundation package tree onto the fixture sourcepath, leaving the module declaration
     * behind so the fixture compilation stays on the classpath instead of turning modular.
     */
    static void copyFoundationSources(Path sourcePath) throws IOException {
        Path foundation = foundationSources().resolve("st");
        try (Stream<Path> sources = Files.walk(foundation)) {
            for (Path source : sources.toList()) {
                Path target = sourcePath.resolve("st").resolve(foundation.relativize(source).toString());
                if (Files.isDirectory(source)) {
                    Files.createDirectories(target);
                } else {
                    Files.copy(source, target);
                }
            }
        }
    }

    /**
     * Compiles the storm-foundation sources to bytecode, standing in for the storm-foundation jar: its
     * JSpecify annotations are class-file references a consumer's class path does not have to resolve.
     */
    static Path compiledFoundationClasses(Path directory) throws IOException, URISyntaxException {
        Path foundationSourceCopy = Files.createDirectories(directory.resolve("foundation-sources"));
        copyFoundationSources(foundationSourceCopy);
        Path foundationClasses = Files.createDirectories(directory.resolve("foundation-classes"));
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        DiagnosticCollector<JavaFileObject> diagnostics = new DiagnosticCollector<>();
        try (StandardJavaFileManager fileManager = compiler.getStandardFileManager(diagnostics, null, StandardCharsets.UTF_8)) {
            List<Path> sources;
            try (Stream<Path> tree = Files.walk(foundationSourceCopy)) {
                sources = tree.filter(path -> path.toString().endsWith(".java")).toList();
            }
            List<String> options = List.of(
                    "-d", foundationClasses.toString(),
                    "-classpath", jarOf(Nullable.class));
            boolean success = compiler.getTask(null, fileManager, diagnostics, options, null,
                    fileManager.getJavaFileObjectsFromPaths(sources)).call();
            assertTrue(success, "foundation sources failed to compile:\n" + diagnostics.getDiagnostics());
        }
        return foundationClasses;
    }

    private static Path foundationSources() {
        String configured = System.getProperty("storm.foundation.sources");
        Path path = configured != null
                ? Path.of(configured)
                : Path.of("..", "storm-foundation", "src", "main", "java");
        assertTrue(Files.isDirectory(path.resolve("st").resolve("orm")),
                "storm-foundation sources not found at " + path.toAbsolutePath());
        return path;
    }

    static String jarOf(Class<?> type) throws URISyntaxException {
        return Path.of(type.getProtectionDomain().getCodeSource().getLocation().toURI()).toString();
    }

    @Test
    void rendersAConvertedRecordComponentAsAColumn() throws Exception {
        Compilation compilation = compile("Owner.java", """
                import st.orm.Convert;
                import st.orm.Converter;
                import st.orm.GenerateMetamodel;

                @GenerateMetamodel
                public record Owner(String name, @Convert(converter = StreetConverter.class) Street street) {}

                record Street(String value) {}

                class StreetConverter implements Converter<String, Street> {
                    public String toDatabase(Street value) { return value == null ? null : value.value(); }
                    public Street fromDatabase(String dbValue) { return dbValue == null ? null : new Street(dbValue); }
                }
                """);
        assertTrue(compilation.success(), compilation.errors());
        String ownerMetamodel = compilation.generatedSource("Owner$Metamodel.java");
        assertTrue(ownerMetamodel.contains("<T, Street, Street> street"),
                "a converted component is a column of its declared type:\n" + ownerMetamodel);
        assertFalse(compilation.generated("Street$Metamodel.java"),
                "a converted record gets no metamodel of its own");
        assertTrue(Files.exists(compilation.classes().resolve("Owner$Metamodel.class")),
                "expected the generated metamodels to compile");
    }

    @Test
    void rendersAConvertedComponentWithConversionDisabledAsAnInlineRecord() throws Exception {
        Compilation compilation = compile("Owner.java", """
                import st.orm.Convert;
                import st.orm.GenerateMetamodel;

                @GenerateMetamodel
                public record Owner(String name, @Convert(disableConversion = true) Address address) {}

                record Address(String street, String city) {}
                """);
        assertTrue(compilation.success(), compilation.errors());
        String ownerMetamodel = compilation.generatedSource("Owner$Metamodel.java");
        assertTrue(ownerMetamodel.contains("Address$Metamodel<T> address"),
                "disabled conversion leaves the record inline:\n" + ownerMetamodel);
    }

    @Test
    void includesARecordNestedInTheRecord() throws Exception {
        Compilation compilation = compile("Owner.java", """
                import st.orm.Convert;
                import st.orm.Converter;
                import st.orm.GenerateMetamodel;

                @GenerateMetamodel
                public record Owner(String name, Address address, @Convert(converter = StreetConverter.class) Street street) {
                    public record Address(String city) {}
                    public record Street(String value) {}
                    public static class StreetConverter implements Converter<String, Street> {
                        public String toDatabase(Street value) { return value == null ? null : value.value(); }
                        public Street fromDatabase(String dbValue) { return dbValue == null ? null : new Street(dbValue); }
                    }
                }
                """);
        assertTrue(compilation.success(), compilation.errors());
        String ownerMetamodel = compilation.generatedSource("Owner$Metamodel.java");
        assertTrue(ownerMetamodel.contains("Owner$Address$Metamodel<T> address"),
                "a record nested in the record gets a metamodel named after both:\n" + ownerMetamodel);
        assertTrue(ownerMetamodel.contains("<T, Owner.Street, Owner.Street> street"),
                "a converted nested record is a column named by its qualified name:\n" + ownerMetamodel);
        assertTrue(Files.exists(compilation.classes().resolve("Owner$Metamodel.class")),
                "expected the generated metamodels to compile");
    }

    @Test
    void rendersAComponentOfADefaultConvertedTypeAsAColumn() throws Exception {
        Compilation compilation = compile("Product.java", """
                import java.math.BigDecimal;
                import st.orm.Convert;
                import st.orm.Converter;
                import st.orm.DefaultConverter;
                import st.orm.GenerateMetamodel;

                @GenerateMetamodel
                public record Product(String name, Money price, @Convert(disableConversion = true) Money listPrice) {}

                record Money(BigDecimal amount) {}

                @DefaultConverter
                class MoneyConverter implements Converter<BigDecimal, Money> {
                    public BigDecimal toDatabase(Money value) { return value == null ? null : value.amount(); }
                    public Money fromDatabase(BigDecimal dbValue) { return dbValue == null ? null : new Money(dbValue); }
                }
                """);
        assertTrue(compilation.success(), compilation.errors());
        String productMetamodel = compilation.generatedSource("Product$Metamodel.java");
        assertTrue(productMetamodel.contains("<T, Money, Money> price"),
                "a component of a default-converted type is a column:\n" + productMetamodel);
        assertTrue(productMetamodel.contains("Money$Metamodel<T> listPrice"),
                "disabled conversion keeps the record inline:\n" + productMetamodel);
    }

    @Test
    void readsDefaultConvertersFromTheConverterIndexOnTheClassPath() throws Exception {
        Path sourcePath = Files.createDirectories(tempDir.resolve("sourcepath"));
        copyFoundationSources(sourcePath);
        String libraries = jarOf(Nonnull.class) + File.pathSeparator
                + jarOf(Nullable.class);
        Compilation library = compile("MoneyConverter.java", """
                import java.math.BigDecimal;
                import st.orm.Converter;
                import st.orm.DefaultConverter;

                @DefaultConverter
                public class MoneyConverter implements Converter<BigDecimal, Money> {
                    public BigDecimal toDatabase(Money value) { return value == null ? null : value.amount(); }
                    public Money fromDatabase(BigDecimal dbValue) { return dbValue == null ? null : new Money(dbValue); }
                }

                record Money(BigDecimal amount) {}
                """, libraries, sourcePath);
        assertTrue(library.success(), library.errors());
        Path index = Files.createDirectories(library.classes().resolve("META-INF/storm")).resolve("st.orm.Converter.idx");
        Files.writeString(index, "MoneyConverter\n");
        Compilation compilation = compile("Product.java", """
                import st.orm.GenerateMetamodel;

                @GenerateMetamodel
                public record Product(String name, Money price) {}
                """, library.classes() + File.pathSeparator + libraries, sourcePath);
        assertTrue(compilation.success(), compilation.errors());
        String productMetamodel = compilation.generatedSource("Product$Metamodel.java");
        assertTrue(productMetamodel.contains("<T, Money, Money> price"),
                "a default converter a dependency lists in its index makes the component a column:\n" + productMetamodel);
        assertFalse(compilation.generated("Money$Metamodel.java"),
                "a default-converted record gets no metamodel of its own");
    }

    // Projections that name their source.

    private static final String CLINIC = """
            import java.util.List;
            import jakarta.annotation.Nonnull;
            import jakarta.annotation.Nullable;
            import st.orm.*;

            record City(@PK Integer id, String name) implements Entity<Integer> {}
            record Address(String street, @FK City city) {}
            record Owner(@PK Integer id, String name, Address address) implements Entity<Integer> {}
            record PetType(@PK Integer id, String name) implements Entity<Integer> {}
            record Pet(@PK Integer id, String name, @FK Ref<PetType> type, @Nullable @FK Owner owner,
                       @Json List<String> tags) implements Entity<Integer> {}
            record Transfer(@PK Integer id, @FK Ref<Owner> seller, @FK Ref<Owner> buyer) implements Entity<Integer> {}

            @ProjectionOf(Pet.class)
            record PetName(@PK Integer id, String name) implements Projection<Integer> {}
            @ProjectionOf(Transfer.class)
            record TransferView(@PK Integer id) implements Projection<Integer> {}
            """;

    @Test
    void listOfAProjectionHasNoPath() throws Exception {
        Compilation compilation = compile("Clinic.java", CLINIC + """
                @ProjectionOf(Pet.class)
                record PetView(@PK Integer id, @FK PetType type, List<String> tags) implements Projection<Integer> {}
                @ProjectionOf(Owner.class)
                record OwnerView(@PK Integer id, String name, List<PetView> pets) implements Projection<Integer> {}
                @ProjectionOf(City.class)
                record CityView(@PK Integer id, @Projected(through = Owner.class, joined = true) List<OwnerView> owners) implements Projection<Integer> {}
                @ProjectionOf(Pet.class) record PetData(String name) implements Data {}
                @ProjectionOf(Owner.class)
                record OwnerData(@PK Integer id, String name, List<PetData> pets) implements Data {}
                """);
        assertTrue(compilation.success(), compilation.errors());
        assertTrue(compilation.generatedSource("OwnerView_.java").contains(" name = "));
        assertFalse(compilation.generatedSource("OwnerView_.java").contains(" pets = "));
        assertFalse(compilation.generatedSource("OwnerView$Metamodel.java").contains("pets"));
        assertFalse(compilation.generatedSource("CityView_.java").contains(" owners = "));
        assertTrue(compilation.generatedSource("OwnerData_.java").contains(" name = "));
        assertFalse(compilation.generatedSource("OwnerData_.java").contains(" pets = "));
    }

    @Test
    void componentIsTypedByTheValueMappingOfTheEntity() throws Exception {
        Compilation compilation = compile("Clinic.java", CLINIC + """
                record Money(int cents) {}
                class MoneyConverter implements Converter<Integer, Money> {
                    public Integer toDatabase(Money value) { return null; }
                    public Money fromDatabase(Integer value) { return null; }
                }
                record Invoice(@PK Integer id, @Json List<String> lines, @Convert(converter = MoneyConverter.class) Money total)
                        implements Entity<Integer> {}
                @ProjectionOf(Invoice.class)
                record InvoiceView(@PK Integer id, List<String> lines, Money total) implements Projection<Integer> {}
                """);
        assertTrue(compilation.success(), compilation.errors());
        String entity = compilation.generatedSource("Invoice$Metamodel.java");
        String projection = compilation.generatedSource("InvoiceView$Metamodel.java");
        for (String field : List.of(" lines;", " total;")) {
            String declaration = entity.lines().filter(line -> line.endsWith(field)).findFirst().orElseThrow();
            assertTrue(projection.contains(declaration), () -> "Expected '" + declaration + "' in: " + projection);
        }
    }

    private String assertClinicError(String projections, String... expected) throws Exception {
        String errors = compile("Clinic.java", CLINIC + projections).errors();
        for (String message : expected) {
            assertTrue(errors.contains(message), () -> "Expected '" + message + "' in: " + errors);
        }
        return errors;
    }

    @Test
    void projectionThatDoesNotFitItsEntityIsRejected() throws Exception {
        assertClinicError("""
                @ProjectionOf(Owner.class) record Plain(Integer id) {}
                @ProjectionOf(Owner.class) record Own(@PK Integer id) implements Entity<Integer> {}
                @ProjectionOf(Owner.class) @DbTable("o") record Table(@PK Integer id) implements Projection<Integer> {}
                sealed interface Animal extends Entity<Integer> permits Cat {}
                record Cat(@PK Integer id) implements Animal {}
                @ProjectionOf(Cat.class) record CatView(@PK Integer id) implements Projection<Integer> {}
                @ProjectionOf(Animal.class) record AnimalView(@PK Integer id) implements Projection<Integer> {}
                @ProjectionOf(Owner.class) record Key(@PK Integer ownerId) implements Projection<Integer> {}
                @ProjectionOf(Pet.class)
                record Keys(@PK Integer id, @FK Owner keeper, @FK City owner, Integer type) implements Projection<Integer> {}
                @ProjectionOf(Pet.class) record PrimitiveKey(Integer id, int type) implements Projection<Integer> {}
                """,
                "@ProjectionOf must only be used on types that implement Projection or Data, and not on an entity: Plain.",
                "@ProjectionOf must only be used on types that implement Projection or Data, and not on an entity: Own.",
                "Table reads the rows of Owner, so @ProjectionOf cannot be combined with @DbTable.",
                "CatView cannot be a projection of Cat", "AnimalView cannot be a projection of Animal",
                "Key.ownerId is not the primary key of Owner. Name the component 'id', as Owner does.",
                "Keys.keeper takes its column from the foreign key of the same name, and Pet declares no foreign key 'keeper'.",
                "Keys.owner refers to City, but the foreign key Pet.owner refers to Owner. Use Owner, or a projection with @ProjectionOf(Owner).",
                "Keys.type has type Integer, but Pet.type is a foreign key to PetType. Use PetType, Ref<PetType>, or a projection with @ProjectionOf(PetType).",
                "PrimitiveKey.type has type int, but Pet.type is a foreign key to PetType.");
    }

    /** A projection that leaves the keys to its source has the metamodel, and the builder, of one that repeats them. */
    @Test
    void keysOfTheSourceAreKeysOfTheProjection() throws Exception {
        Compilation compilation = compile("Clinic.java", CLINIC + """
                record Region(String country, @Nullable String state) {}
                record Chip(@PK Integer id, @UK Region region, @UK String code, @Nullable @UK(nullsDistinct = false) String label,
                            @Nullable @UK String note, @UK @FK Pet pet, @UK @Json List<String> codes) implements Entity<Integer> {}
                @ProjectionOf(Chip.class)
                record ChipMarked(@PK Integer id, @UK Region region, @UK String code, @Nullable @UK(nullsDistinct = false) String label,
                                  @Nullable @UK String note, @UK @FK Pet pet, @UK List<String> codes) implements Projection<Integer> {}
                @ProjectionOf(Chip.class)
                record ChipPlain(Integer id, Region region, String code, @Nullable String label, @Nullable String note, Pet pet,
                                 List<String> codes) implements Projection<Integer> {}
                @ProjectionOf(Pet.class) record PetPlain(Integer id, @Nullable Ref<OwnerPlain> owner) implements Projection<Integer> {}
                @ProjectionOf(Owner.class) record OwnerPlain(Integer id, List<PetPlainName> pets) implements Projection<Integer> {}
                @ProjectionOf(Pet.class) record PetPlainName(String name) implements Data {}
                record Scan(@PK Integer id, @FK Chip chip) implements Entity<Integer> {}
                @ProjectionOf(Scan.class) record ScanView(Integer id) implements Data {}
                @ProjectionOf(Chip.class) record ChipScans(Integer id, List<ScanView> note) implements Projection<Integer> {}
                """);
        assertTrue(compilation.success(), compilation.errors());
        for (String file : List.of("%s_.java", "%s$Metamodel.java", "%s$NullableMetamodel.java")) {
            String marked = compilation.generatedSource(file.formatted("ChipMarked"));
            assertEquals(marked.replace("ChipMarked", "ChipPlain"), compilation.generatedSource(file.formatted("ChipPlain")));
        }
        assertTrue(compilation.generatedSource("ChipPlain_.java").contains("AbstractKeyMetamodel<ChipPlain, java.lang.String, java.lang.String> code"),
                compilation.generatedSource("ChipPlain_.java"));
        // A list with the name of a unique key holds rows, which are no key of the chip.
        assertFalse(compilation.generatedSource("ChipScans$Metamodel.java").contains(" note"), compilation.generatedSource("ChipScans$Metamodel.java"));
        // The class that declares a nullable key reports it.
        for (String field : List.of("region", "note")) {
            assertEquals(List.of("Chip", "ChipMarked"), compilation.warnings().stream()
                    .filter(warning -> warning.contains("Unique key field '" + field + "'"))
                    .map(warning -> warning.replaceAll("(?s).*Unique key field '\\w+' on (\\w+) .*", "$1"))
                    .sorted().toList());
        }
    }

    @Test
    void foreignKeyToATypeWithoutAPrimaryKeyIsRejected() throws Exception {
        assertClinicError("""
                @ProjectionOf(Owner.class) record OwnerName(String name) implements Data {}
                @ProjectionOf(Pet.class) record Inlined(@PK Integer id, @Nullable @FK OwnerName owner) implements Projection<Integer> {}
                @ProjectionOf(Pet.class) record Referred(@Nullable @FK Ref<OwnerName> owner) implements Data {}
                record Reading(double temperature) implements Data {}
                record Alarm(@PK Integer id, @FK Reading reading) implements Entity<Integer> {}
                """,
                "Inlined.owner is a foreign key to OwnerName, which has no primary key. Declare the key of OwnerName with @PK.",
                "Referred.owner is a foreign key to OwnerName, which has no primary key. Declare the key of OwnerName with @PK.",
                "Alarm.reading is a foreign key to Reading, which has no primary key. Declare the key of Reading with @PK.");
    }

    /** A sealed type has the primary key of its subtypes, and a type that is not Data is refused for that. */
    @Test
    void foreignKeyToATypeWhosePrimaryKeyIsNotItsOwnIsLeftToTheRuntime() throws Exception {
        String errors = compile("Clinic.java", CLINIC + """
                sealed interface Animal extends Entity<Integer> permits Cat {}
                record Cat(@PK Integer id) implements Animal {}
                sealed interface Commentable extends Data permits Post {}
                record Post(@PK Integer id) implements Commentable, Entity<Integer> {}
                record Comment(@PK Integer id, @FK Ref<Animal> animal, @FK Ref<Commentable> target, @FK Ref<Cat> cat)
                        implements Entity<Integer> {}
                """).errors();
        assertFalse(errors.contains("has no primary key"), errors);
    }

    @Test
    void foreignKeyThatIsNullableOnTheSourceIsNullableOnTheProjection() throws Exception {
        assertClinicError("""
                @org.jspecify.annotations.NullUnmarked
                record Visit(@PK Integer id, @FK Ref<Pet> pet, @Nonnull @FK Ref<Owner> payer) implements Entity<Integer> {}
                record Tag(@PK Integer id, @FK @org.jspecify.annotations.Nullable Ref<Pet> pet) implements Entity<Integer> {}
                @ProjectionOf(Owner.class) record OwnerName(@PK Integer id, String name) implements Projection<Integer> {}
                @ProjectionOf(Pet.class) record Inlined(@PK Integer id, @FK OwnerName owner) implements Projection<Integer> {}
                @ProjectionOf(Pet.class) record Referred(@PK Integer id, @Nonnull @FK Ref<Owner> owner) implements Projection<Integer> {}
                @ProjectionOf(Visit.class) record Unmarked(@PK Integer id, @FK Ref<Pet> pet) implements Projection<Integer> {}
                @ProjectionOf(Tag.class) record Typed(@PK Integer id, @FK Ref<Pet> pet) implements Projection<Integer> {}
                """,
                "Inlined.owner is not nullable, but the foreign key Pet.owner is. Declare it nullable.",
                "Referred.owner is not nullable, but the foreign key Pet.owner is. Declare it nullable.",
                "Unmarked.pet is not nullable, but the foreign key Visit.pet is. Declare it nullable.",
                "Typed.pet is not nullable, but the foreign key Tag.pet is. Declare it nullable.");
    }

    @Test
    void foreignKeyIsAsNullableAsOnTheSourceOrMore() throws Exception {
        Compilation compilation = compile("Clinic.java", CLINIC + """
                @org.jspecify.annotations.NullUnmarked
                record Visit(@PK Integer id, @FK Ref<Pet> pet, @Nonnull @FK Ref<Owner> payer) implements Entity<Integer> {}
                record Passport(@Nullable @PK(generation = GenerationStrategy.NONE) @FK Ref<Pet> pet) implements Entity<Integer> {}
                @ProjectionOf(Pet.class)
                record PetView(@PK Integer id, @Nullable @FK Ref<PetType> type, @FK @org.jspecify.annotations.Nullable Owner owner)
                        implements Projection<Integer> {}
                @org.jspecify.annotations.NullUnmarked @ProjectionOf(Visit.class)
                record VisitView(@PK Integer id, @FK Ref<Pet> pet, @FK Ref<Owner> payer) implements Projection<Integer> {}
                @ProjectionOf(Visit.class) record Payer(@PK Integer id, @FK Ref<Owner> payer) implements Projection<Integer> {}
                @ProjectionOf(Passport.class)
                record PassportView(@PK(generation = GenerationStrategy.NONE) @FK Ref<Pet> pet) implements Projection<Integer> {}
                """);
        assertTrue(compilation.success(), compilation.errors());
    }

    /** The compiler does not show the annotations on the types of a class file, so a missing one tells nothing. */
    @Test
    void nullabilityOfACompiledProjectionIsLeftToTheRuntime() throws Exception {
        Compilation library = compile("PetView.java", """
                package clinic;

                import st.orm.*;

                @ProjectionOf(PetView.Pet.class)
                public record PetView(@PK Integer id, @FK @org.jspecify.annotations.Nullable Ref<Owner> owner)
                        implements Projection<Integer> {
                    public record Owner(@PK Integer id) implements Entity<Integer> {}
                    public record Pet(@PK Integer id, @jakarta.annotation.Nullable @FK Ref<Owner> owner)
                            implements Entity<Integer> {}
                }
                """);
        assertTrue(library.success(), library.errors());
        Path libraryClasses = tempDir.resolve("library-classes");
        Files.move(library.classes(), libraryClasses);
        // A library that is built without the processor has no metamodel, so the application generates it.
        for (Path directory : List.of(library.generatedSources(), libraryClasses.resolve("clinic"))) {
            try (Stream<Path> files = Files.walk(directory)) {
                for (Path file : files.filter(Files::isRegularFile).toList()) {
                    if (directory.equals(library.generatedSources()) || file.getFileName().toString().matches(".*(_|Metamodel).*")) {
                        Files.delete(file);
                    }
                }
            }
        }
        Compilation application = compile("Visit.java", """
                package visits;

                import st.orm.*;

                public record Visit(@PK Integer id, @FK clinic.PetView pet) implements Entity<Integer> {}
                """,
                jarOf(Nonnull.class) + File.pathSeparator
                        + jarOf(Nullable.class) + File.pathSeparator + libraryClasses,
                tempDir.resolve("sourcepath"));
        assertTrue(application.success(), application.errors());
        assertTrue(application.generated("clinic/PetView$Metamodel.java"));
    }

    @Test
    void componentThatTheSourceDoesNotHaveIsRejected() throws Exception {
        String errors = compile("Clinic.java", CLINIC + """
                @ProjectionOf(Owner.class) record Misspelled(@PK Integer id, String nmae) implements Projection<Integer> {}
                @ProjectionOf(Owner.class) record Extra(@PK Integer id, @DbColumn("n") String nick) implements Projection<Integer> {}
                @ProjectionOf(Owner.class) record Pets(@PK Integer id, @Json List<PetName> pets) implements Projection<Integer> {}
                @ProjectionOf(Owner.class) record Rows(@PK Integer id, java.util.Set<PetName> pets) implements Projection<Integer> {}
                """).errors();
        for (String path : List.of("Misspelled.nmae", "Extra.nick", "Pets.pets")) {
            assertTrue(errors.contains(path + " is not a component of Owner. Use the name of a component of Owner, name the path it reads with @Projected, or map the column on Owner."), errors);
        }
        assertFalse(errors.contains("Rows.pets is not a component"), errors);
    }

    @Test
    void sourceIsAnyTypeThatMapsATableOrAQuery() throws Exception {
        Compilation compilation = compile("Clinic.java", CLINIC + """
                @DbTable("pet") record PetRow(@PK Integer id, String name, @FK Ref<Owner> owner) implements Data {}
                @ProjectionQuery("SELECT id, name, owner_id FROM pet")
                record PetQuery(@PK Integer id, String name, @FK Ref<Owner> owner) implements Projection<Integer> {}
                record Reading(double temperature, int humidity) implements Data {}
                @ProjectionOf(PetRow.class) record RowName(String name) implements Data {}
                @ProjectionOf(PetQuery.class) record QueryName(String name) implements Data {}
                @ProjectionOf(Reading.class) record Temperature(double temperature) implements Data {}
                @ProjectionOf(Owner.class)
                record OwnerView(@PK Integer id, List<RowName> rows, List<QueryName> queried) implements Data {}
                """);
        assertTrue(compilation.success(), compilation.errors());
    }

    @Test
    void sourceWithoutAPrimaryKeyOrWithASourceOfItsOwnIsRejected() throws Exception {
        assertClinicError("""
                record Reading(double temperature, @FK Ref<Owner> owner) implements Data {}
                @ProjectionOf(Reading.class) record Temperature(double temperature) implements Data {}
                @ProjectionOf(Reading.class) record Keyed(@PK double temperature) implements Data {}
                @ProjectionOf(Owner.class) record OwnerView(@PK Integer id, List<Temperature> readings) implements Data {}
                @ProjectionOf(PetName.class) record Chained(String name) implements Data {}
                """,
                "Keyed.temperature is marked as @PK, but Reading has no primary key. Remove @PK.",
                "OwnerView.readings cannot be read: Reading has no primary key, which orders the elements of a list.",
                "Chained cannot be a projection of PetName, which is a projection of Pet itself. Use @ProjectionOf(Pet).");
    }

    @Test
    void componentThatDiffersFromItsEntityIsRejected() throws Exception {
        assertClinicError("""
                record Named(@PK("named_id") Integer id, @DbColumn("full_name") String name, @FK("home") Ref<City> city,
                             @DbColumns({@DbColumn("a"), @DbColumn(value = "b", escape = true)}) CatId pair,
                             @Convert(disableConversion = true) Address address) implements Entity<Integer> {}
                @ProjectionOf(Named.class)
                record Renamed(@PK("id") Integer id, @DbColumn(name = "name") String name, @FK("town") Ref<City> city,
                               @DbColumns({@DbColumn("a"), @DbColumn("b")}) CatId pair, Street address) implements Projection<Integer> {}
                record CatId(int number, String breed) {}
                record Passport(@PK(generation = GenerationStrategy.NONE) @FK Ref<Owner> owner) implements Entity<Owner> {}
                @ProjectionOf(Owner.class) record Key(@PK Long id) implements Projection<Long> {}
                @ProjectionOf(Owner.class) record KeyRecord(@PK CatId id) implements Data {}
                @ProjectionOf(Owner.class) record Id(String name) implements Projection<Long> {}
                @ProjectionOf(Passport.class) record PassportView(@PK @FK Ref<Owner> owner) implements Projection<Owner> {}
                record Street(String street) {}
                @ProjectionOf(Owner.class) record Narrowed(@PK Integer id, Street address) implements Projection<Integer> {}
                @ProjectionOf(Owner.class) record Numbers(@PK Integer id, int[] address) implements Projection<Integer> {}
                """,
                "Renamed.id takes its column from Named.id. Remove the column name.",
                "Renamed.name takes its column from Named.name. Remove the column name.",
                "Renamed.city takes its column from Named.city. Remove the column name.",
                "Renamed.pair takes its column from Named.pair. Remove the column name.",
                "Renamed.address has type Street, but Named.address has type Address.",
                "Key.id has type Long, but the primary key Owner.id has type Integer.",
                "KeyRecord.id has type CatId, but the primary key Owner.id has type Integer.",
                "Projection Key declares id type Long, but the primary key Owner.id identifies rows by Integer.",
                "Projection Id declares id type Long, but the primary key Owner.id identifies rows by Integer.",
                "Projection PassportView declares id type Owner, but the primary key Passport.owner identifies rows by Integer.",
                "Narrowed.address has type Street, but Owner.address has type Address. An inline record takes its columns from its own components, so both must have the same type.",
                "Numbers.address has type int[], but Owner.address has type Address.");
    }

    @Test
    void uuidInAnotherFormThanItsSourceIsRejected() throws Exception {
        assertClinicError("""
                record Clinic(@PK(generation = GenerationStrategy.NONE) @DbUuid(UuidType.BINARY) java.util.UUID id,
                              java.util.UUID code, @DbUuid(UuidType.TEXT) java.util.UUID token) implements Entity<java.util.UUID> {}
                record Room(@PK Integer id, @FK Clinic clinic) implements Entity<Integer> {}
                @ProjectionOf(Clinic.class)
                record ClinicView(@PK @DbUuid(UuidType.TEXT) java.util.UUID id, @DbUuid(UuidType.BINARY) java.util.UUID code,
                                  @DbUuid java.util.UUID token) implements Projection<java.util.UUID> {}
                @ProjectionOf(Room.class)
                record RoomView(@PK Integer id, @DbUuid @Projected("clinic.id") java.util.UUID clinicId) implements Projection<Integer> {}
                """,
                "ClinicView.id stores its UUID in another form than Clinic.id. Remove @DbUuid.",
                "ClinicView.code stores its UUID in another form than Clinic.code. Remove @DbUuid.",
                "ClinicView.token stores its UUID in another form than Clinic.token. Remove @DbUuid.",
                "RoomView.clinicId stores its UUID in another form than Room.clinic.id. Remove @DbUuid.");
    }

    @Test
    void uuidInTheFormOfItsSourceIsAccepted() throws Exception {
        Compilation compilation = compile("Clinic.java", CLINIC + """
                record Clinic(@PK(generation = GenerationStrategy.NONE) @DbUuid(UuidType.BINARY) java.util.UUID id,
                              @DbUuid java.util.UUID code, @DbUuid(UuidType.TEXT) java.util.UUID token,
                              java.util.UUID badge) implements Entity<java.util.UUID> {}
                @ProjectionOf(Clinic.class)
                record ClinicView(@PK java.util.UUID id, java.util.UUID code, java.util.UUID token,
                                  java.util.UUID badge) implements Projection<java.util.UUID> {}
                @ProjectionOf(Clinic.class)
                record ClinicForms(@PK @DbUuid(UuidType.BINARY) java.util.UUID id, @DbUuid(UuidType.NATIVE) java.util.UUID code,
                                   @DbUuid(UuidType.TEXT) java.util.UUID token,
                                   @DbUuid java.util.UUID badge) implements Projection<java.util.UUID> {}
                @ProjectionOf(Clinic.class)
                record ClinicBadge(@PK java.util.UUID id,
                                   @DbUuid(UuidType.NATIVE) java.util.UUID badge) implements Projection<java.util.UUID> {}
                """);
        assertTrue(compilation.success(), compilation.errors());
    }

    @Test
    void componentThatFitsItsEntityIsAccepted() throws Exception {
        Compilation compilation = compile("Clinic.java", CLINIC + """
                enum Size { SMALL, LARGE }
                record CatId(int number, String breed) {}
                record Named(@PK("named_id") Integer id, @DbColumn("full_name") String name, @FK("home") Ref<City> city,
                             @DbColumns({@DbColumn("a"), @DbColumn("b")}) CatId pair, @DbEnum(EnumType.ORDINAL) Size size,
                             @Json Address address, @Convert(disableConversion = true) Address other) implements Entity<Integer> {}
                record Passport(@PK(generation = GenerationStrategy.NONE) @FK Ref<Named> owner) implements Entity<Integer> {}
                record Summary(String street) {}
                @ProjectionOf(Named.class)
                record Same(@PK(name = "named_id") Integer id, @DbColumn(name = "full_name") String name, @FK("home") City city,
                            @DbColumns({@DbColumn("a"), @DbColumn("b")}) CatId pair, Size size, @Json Summary address, Address other)
                        implements Projection<Integer> {}
                @ProjectionOf(Named.class) record WithoutId(String name) implements Projection<Void> {}
                @ProjectionOf(Passport.class)
                record PassportView(@PK(generation = GenerationStrategy.NONE) @FK Ref<Named> owner) implements Projection<Integer> {}
                """);
        assertTrue(compilation.success(), compilation.errors());
    }

    @Test
    void entityThatDoesNotExistIsReportedByTheCompiler() throws Exception {
        String errors = compile("Clinic.java", CLINIC + """
                @ProjectionOf(Missing.class) record MissingView(@PK Integer id, List<PetName> pets) implements Projection<Integer> {}
                @ProjectionOf(Owner.class) record OwnerView(@PK Integer id, List<MissingView> all) implements Projection<Integer> {}
                record Pets(@PK Integer id, @FK Missing missing) implements Entity<Integer> {}
                @ProjectionOf(Pets.class) record PetsView(@PK Integer id) implements Projection<Integer> {}
                @ProjectionOf(City.class) record CityView(@PK Integer id, List<PetsView> pets) implements Projection<Integer> {}
                """).errors();
        assertTrue(errors.contains("Missing"), errors);
        assertFalse(errors.contains("holds rows of"), errors);
        assertFalse(errors.contains("is a list of"), errors);
        assertFalse(errors.contains("cannot be read"), errors);
    }

    /**
     * The processor sees less than the runtime does, such as a converter of a module that is not on its class path, so what
     * it cannot be sure of it leaves to the validation at run time.
     */
    @Test
    void whatDependsOnAConverterIsLeftToTheRuntime() throws Exception {
        String errors = compile("Clinic.java", CLINIC + """
                record Litter(List<Pet> pets) {}
                record Origin(@FK Ref<Owner> breeder) {}
                record Kennel(@PK Integer id, Litter litter) implements Entity<Integer> {}
                record Puppy(@PK Integer id, String mail, @FK Ref<Owner> owner, Origin origin) implements Entity<Integer> {}
                record Email(String value) {}
                @ProjectionOf(Puppy.class) record PuppyView(Email mail) implements Data {}
                @ProjectionOf(Owner.class) record OwnerView(@PK Integer id, List<PuppyView> puppies) implements Projection<Integer> {}
                record Rescued(@PK Integer id, Origin origin) implements Entity<Integer> {}
                @ProjectionOf(Rescued.class) record RescuedView(@PK Integer id) implements Projection<Integer> {}
                @ProjectionOf(Owner.class) record Rescuer(@PK Integer id, List<RescuedView> pets) implements Projection<Integer> {}
                record Holder(@PK Integer id, OwnerView owner) implements Entity<Integer> {}
                """).errors();
        for (String rule : List.of("holds rows of", "is ambiguous", "cannot be read", "which has a list", "has type")) {
            assertFalse(errors.contains(rule), errors);
        }
    }

    /** An entity, and a projection that maps a table or a query by itself, bring the foreign key of the list themselves. */
    @Test
    void listHoldsEntitiesAndProjectionsWithoutASource() throws Exception {
        Compilation compilation = compile("Clinic.java", CLINIC + """
                @ProjectionQuery("SELECT id, owner_id FROM pet WHERE id > 5")
                record LatePet(@PK Integer id, @FK Ref<Owner> owner) implements Projection<Integer> {}
                @ProjectionOf(Owner.class)
                record OwnerWithPets(@PK Integer id, List<Pet> pets, @Projected(through = LatePet.class, joined = true) List<LatePet> latePets) implements Projection<Integer> {}
                @ProjectionOf(City.class)
                record CityWithOwners(@PK Integer id, List<OwnerWithPets> owners, List<Owner> all) implements Projection<Integer> {}
                @ProjectionOf(Pet.class)
                record PetView(@PK Integer id, @Nullable @FK Ref<OwnerView> owner) implements Projection<Integer> {}
                @ProjectionOf(Owner.class)
                record OwnerView(@PK Integer id, List<PetView> pets) implements Projection<Integer> {}
                """);
        assertTrue(compilation.success(), compilation.errors());
    }

    private static final String PATHS = CLINIC + """
            record Money(int cents) {}
            class MoneyConverter implements Converter<Integer, Money> {
                public Integer toDatabase(Money value) { return null; }
                public Money fromDatabase(Integer value) { return null; }
            }
            record Chip(@PK Integer id, @UK String code, @FK Pet pet) implements Entity<Integer> {}
            record Visit(@PK Integer id, @FK Ref<Pet> pet, @FK Ref<Chip> chip, @Convert(converter = MoneyConverter.class) Money fee)
                    implements Entity<Integer> {}
            """;

    /** A component of a projection has the type, the key and the converter of the component its path leads to. */
    @Test
    void componentReadsTheOneItsPathLeadsTo() throws Exception {
        Compilation compilation = compile("Clinic.java", PATHS + """
                @ProjectionOf(Pet.class)
                record PetSummary(@Projected("id") Integer petId,
                                  @Projected("name") String petName,
                                  @Nullable @Projected("owner.name") String ownerName,
                                  @Nullable @Projected("owner.id") Integer ownerId,
                                  @Nullable @Projected("owner.address.city.name") String cityName,
                                  @Nullable @Projected("owner.address.city") City city,
                                  @Nullable @Projected("owner") Ref<Owner> keeper,
                                  @Projected("tags") List<String> labels) implements Projection<Integer> {}
                @ProjectionOf(Visit.class)
                record VisitSummary(Integer id,
                                    @Projected("pet.name") String petName,
                                    @Projected("pet.tags") List<String> labels,
                                    @Projected("chip.code") String chipCode,
                                    @Projected("fee") Money price,
                                    @Projected("pet") PetSummary animal) implements Projection<Integer> {}
                @ProjectionOf(Chip.class)
                record ChipLabel(@PK @Projected("id") Integer number, @Projected("code") String label) implements Projection<Integer> {}
                @ProjectionOf(Pet.class)
                record PetKeys(Integer id, @Nullable Ref<Owner> owner) implements Projection<Integer> {}
                record Stay(@PK Integer id, @FK Ref<PetKeys> pet) implements Entity<Integer> {}
                @ProjectionOf(Stay.class)
                record StayKeys(Integer id, @Projected("pet.id") Integer petId, @Nullable @Projected("pet.owner") Ref<Owner> keeper)
                        implements Projection<Integer> {}
                @ProjectionOf(Owner.class)
                record Sales(Integer id, @Projected(value = "seller", through = Data.class) List<Transfer> sales) implements Projection<Integer> {}
                @ProjectionOf(City.class)
                record CityPets(Integer id, @Projected("owner.address.city") List<PetName> pets) implements Projection<Integer> {}
                """);
        assertTrue(compilation.success(), compilation.errors());
        assertEquals(declaration(compilation, "Pet", "id"), declaration(compilation, "PetSummary", "petId"));
        assertEquals(declaration(compilation, "Pet", "tags"), declaration(compilation, "PetSummary", "labels"));
        assertEquals(declaration(compilation, "Pet", "tags"), declaration(compilation, "VisitSummary", "labels"));
        assertEquals(declaration(compilation, "Visit", "fee"), declaration(compilation, "VisitSummary", "price"));
        assertEquals(declaration(compilation, "Chip", "code"), declaration(compilation, "ChipLabel", "label"));
        // A key of another row identifies no row of the projection.
        assertEquals(declaration(compilation, "Pet", "name"), declaration(compilation, "PetSummary", "ownerId").replace("Integer", "String"));
        assertEquals(declaration(compilation, "Pet", "name"), declaration(compilation, "VisitSummary", "chipCode"));
        assertFalse(compilation.generatedSource("CityPets_.java").contains(" pets = "));
    }

    /** Returns the type of a field of a generated metamodel, without the type that declares the field. */
    private static String declaration(Compilation compilation, String type, String field) throws Exception {
        return compilation.generatedSource(type + "$Metamodel.java").lines()
                .filter(line -> line.endsWith(" " + field + ";"))
                .findFirst().orElseThrow()
                .replace(" " + field + ";", "")
                .replace("fixtures." + type, "")
                .replace("<" + type, "<")
                .replace("<T, " + type, "<T, ");
    }

    @Test
    void pathThatDoesNotFitTheComponentIsRejected() throws Exception {
        String errors = assertClinicError("""
                sealed interface Animal extends Entity<Integer> permits Cat {}
                record Cat(@PK Integer id, String name) implements Animal {}
                record Adoption(@PK Integer id, @FK Animal animal) implements Entity<Integer> {}
                @ProjectionOf(Owner.class)
                record OwnerPets(Integer id, @Projected("name") String title, List<PetName> pets) implements Projection<Integer> {}
                record Stay(@PK Integer id, @FK Ref<OwnerPets> owner, @FK Ref<Pet> pet) implements Entity<Integer> {}
                record Tag(String value) {}
                class TagConverter implements Converter<String, Tag> {
                    public String toDatabase(Tag value) { return null; }
                    public Tag fromDatabase(String value) { return null; }
                }
                record Meter(@PK Integer id, int amount, @Convert(converter = TagConverter.class) Tag tag, @FK int owner)
                        implements Entity<Integer> {}
                @ProjectionOf(Meter.class)
                record MeterView(@Projected("amount.value") int amount, @Projected("tag.value") String tag, @Projected("") String empty,
                                 @PK @Projected("amount") Integer key) implements Data {}
                @ProjectionOf(Owner.class) record OwnerMeters(@PK Integer id, @Projected("owner") List<Meter> meters) implements Projection<Integer> {}
                @QueryColumn(field = "nameFolded", type = String.class)
                record Folded(@PK Integer id, String name, @FK Owner owner) implements Entity<Integer> {}
                @QueryColumn(field = "nameFolded", type = String.class)
                @QueryColumn(field = "nameUpper", type = String.class)
                @ProjectionOf(Folded.class)
                record FoldedLine(@PK Integer id, @Projected("owner.name") String ownerName) implements Projection<Integer> {}
                @QueryColumn(field = "nameLower", type = String.class)
                @ProjectionOf(Folded.class)
                record FoldedName(@PK Integer id, String name) implements Projection<Integer> {}
                @ProjectionOf(Pet.class)
                record UniqueName(@UK @Nullable @Projected("owner.name") String ownerName, @UK @Nullable @Projected("owner.id") Integer ownerId,
                              @UK @Projected("name") String title) implements Data {}
                record SeatKey(int row, int place) {}
                record Seat(@PK SeatKey id, String label) implements Entity<SeatKey> {}
                record SeatNote(@PK @FK Seat seat, String text) implements Entity<Seat> {}
                @ProjectionOf(SeatNote.class)
                record UniqueSeat(@UK @Projected("seat.id") SeatKey seatId, @UK @Projected("seat.id.row") int row,
                              @UK @Projected("seat.label") String label) implements Data {}
                @ProjectionOf(Pet.class)
                record Wrong(@Projected("owner.nme") String misspelled,
                             @Projected("name.first") String beyond,
                             @Projected("tags.size") Integer size,
                             @Projected("owner.name") String notNullable,
                             @PK @Projected("owner.id") Integer otherKey,
                             @FK @Projected("name") Owner noKey,
                             @Nullable @Projected("owner") City otherTarget,
                             @DbColumn("n") @Projected("name") String column,
                             @Nullable @Projected("owner.address") City otherRecord,
                             @Projected String nothing) implements Data {}
                @ProjectionOf(Adoption.class) record Sealed(Integer id, @Projected("animal.name") String name) implements Projection<Integer> {}
                @ProjectionOf(Stay.class)
                record StayView(Integer id, @Projected("owner.pets") Integer list, @Projected("owner.title") String mapped) implements Projection<Integer> {}
                record NoProjection(@PK Integer id, @Projected("name") String title) implements Entity<Integer> {}
                record Details(@Projected("name") String title) {}
                record Inlining(@PK Integer id, @Inline Details details) implements Entity<Integer> {}
                @ProjectionOf(Pet.class) record PetTitle(@PK Integer id, @Projected("name") String title) implements Projection<Integer> {}
                record Holder(@PK Integer id, @FK PetTitle pet) implements Entity<Integer> {}
                @ProjectionOf(Stay.class) record StayTitle(@PK Integer id, @FK PetTitle pet) implements Projection<Integer> {}
                record HolderOfHolder(@PK Integer id, @FK StayTitle stay) implements Entity<Integer> {}
                @ProjectionOf(City.class) record CityPets(@PK Integer id, @Projected("owner.address.city") List<Pet> pets) implements Projection<Integer> {}
                record HolderOfList(@PK Integer id, @FK CityPets city) implements Entity<Integer> {}
                record Filled(@FK PetTitle pet, int score) implements Data {}
                @ProjectionOf(City.class)
                record Lists(@PK Integer id, @Projected("owner") List<PetName> pets, @Projected("name") List<Owner> owners,
                             @Projected("owner.street") List<PetName> others) implements Projection<Integer> {}
                """,
                "Wrong.misspelled follows the path 'owner.nme' from Pet, but Owner has no component 'nme'.",
                "Wrong.beyond follows the path 'name.first' from Pet, but 'name' is one column, which has no components.",
                "Wrong.size follows the path 'tags.size' from Pet, but 'tags' is one column, which has no components.",
                "Wrong.notNullable is not nullable, but Pet.owner on its path is. Declare it nullable.",
                "Wrong.otherKey is marked as @PK, but Pet.owner.id is not the primary key of Pet. Remove @PK.",
                "Wrong.noKey is marked as @FK, but Pet.name is no foreign key. Remove @FK.",
                "Wrong.otherTarget refers to City, but the foreign key Pet.owner refers to Owner.",
                "Wrong.column takes its column from Pet.name. Remove the column name.",
                "Wrong.otherRecord has type City, but Pet.owner.address has type Address.",
                "Wrong.nothing has a @Projected that names no path and no type to go through, and joins nothing. Remove @Projected.",
                "Sealed.name follows the path 'animal.name' from Adoption, but Animal is a sealed type, whose components differ per row. End the "
                        + "path at the foreign key to it.",
                "StayView.list follows the path 'owner.pets' from Stay, but 'pets' is a list of OwnerPets, which holds rows of another table.",
                "StayView.mapped follows the path 'owner.title' from Stay, but OwnerPets maps 'title' by path itself. Refer to Owner in place of OwnerPets.",
                "NoProjection.title is not a component of a projection with @ProjectionOf, so @Projected does not apply to it. Remove @Projected.",
                "Details.title is not a component of a projection with @ProjectionOf, so @Projected does not apply to it. Remove @Projected.",
                "Holder.pet refers to PetTitle, which maps a component by path from Pet. Such a projection is part of a projection with "
                        + "@ProjectionOf, and of no other type. Refer to it as Ref<PetTitle>, or to Pet.",
                "Lists.pets follows the path 'owner' from Pet, which refers to Owner. The path of a list ends at a foreign key to City.",
                "Lists.owners follows the path 'name' from Owner, which is no foreign key. The path of a list ends at a foreign key to City.",
                "Lists.others follows the path 'owner.street' from Pet, but Owner has no component 'street'.",
                "MeterView.amount follows the path 'amount.value' from Meter, but 'amount' is one column, which has no components.",
                "MeterView.tag follows the path 'tag.value' from Meter, but 'tag' is one column, which has no components.",
                "MeterView.empty has a @Projected that names no path and no type to go through, and joins nothing. Remove @Projected.",
                "MeterView.key is marked as @PK, but Meter.amount is not the primary key of Meter. Remove @PK.",
                "HolderOfHolder.stay refers to StayTitle, which maps a component by path from Stay.",
                "HolderOfList.city refers to CityPets, which has a list.",
                "FoldedLine maps a component by path, so its query column 'nameUpper' is one of Folded. Declare it on Folded.",
                "UniqueName.ownerName is marked as @UK, but Pet.owner.name is a column of another row and no key of Pet. Remove @UK.",
                "UniqueSeat.row is marked as @UK, but SeatNote.seat.id.row is a column of another row and no key of SeatNote. Remove @UK.",
                "UniqueSeat.label is marked as @UK, but SeatNote.seat.label is a column of another row and no key of SeatNote. Remove @UK.");
        // The key of the owner is the foreign key column of the pet, and the name is a column of the pet as well.
        assertFalse(errors.contains("UniqueName.ownerId is marked"), errors);
        assertFalse(errors.contains("UniqueName.title is marked"), errors);
        assertFalse(errors.contains("UniqueSeat.seatId is marked"), errors);
        assertFalse(errors.contains("which maps a component by path from City"), errors);
        // The source declares the one, and a projection that maps no component by path has query columns of its own.
        assertFalse(errors.contains("query column 'nameFolded'"), errors);
        assertFalse(errors.contains("query column 'nameLower'"), errors);
        // The caller fills this record, and no foreign key of a number leads to a type.
        assertFalse(errors.contains("Filled.pet"), errors);
        assertFalse(errors.contains("OwnerMeters.meters"), errors);
    }

    @Test
    void pathThroughATypeThatIsNotKnownIsLeftToTheValidation() throws Exception {
        Compilation compilation = compile("Clinic.java", CLINIC + """
                record Empty() {}
                record Odd(@PK Integer id, Empty extra) implements Entity<Integer> {}
                @ProjectionOf(Odd.class)
                record OddView(Integer id, @Projected("extra.name") String name, @Projected("extra.city") City city)
                        implements Projection<Integer> {}
                @ProjectionOf(City.class)
                record Odds(Integer id, @Projected("extra.city") List<Odd> odds) implements Projection<Integer> {}
                """);
        assertTrue(compilation.success(), compilation.errors());
    }

    /** A transfer refers to two owners. A list follows the key it names, and holds the transfers or the other owner. */
    @Test
    void listFollowsTheForeignKeyItNames() throws Exception {
        Compilation compilation = compile("Clinic.java", CLINIC + """
                @ProjectionOf(Owner.class)
                record Trader(Integer id,
                              @Projected(value = "seller", through = Transfer.class) List<Transfer> sales,
                              @Projected(value = "buyer", through = Transfer.class, joined = true) List<TransferView> purchases,
                              @Projected(value = "seller", through = Transfer.class) List<Owner> buyers,
                              @Projected(through = Pet.class) List<PetName> pets) implements Projection<Integer> {}
                record Resident(@PK Integer id, @Inline Address address, @FK Ref<City> birthplace) implements Entity<Integer> {}
                @ProjectionOf(City.class)
                record CityView(Integer id,
                                @Projected(value = "birthplace", through = Resident.class) List<Resident> natives,
                                @Projected(value = "address.city", through = Resident.class) List<Resident> residents)
                        implements Projection<Integer> {}
                """);
        assertTrue(compilation.success(), compilation.errors());
    }

    /** A coupling table of another module can connect a list, and a record without known components can hold a key. */
    @Test
    void listThatMayBeConnectedIsLeftToTheValidation() throws Exception {
        Compilation compilation = compile("Clinic.java", CLINIC + """
                record Standalone(@PK Integer id) implements Projection<Integer> {}
                record Empty() {}
                record Odd(@PK Integer id, Empty extra, @FK Owner owner, @FK City city) implements Entity<Integer> {}
                @ProjectionOf(Owner.class) record Owned(@PK Integer id, List<Standalone> pets) implements Projection<Integer> {}
                @ProjectionOf(City.class) record Unconnected(@PK Integer id, List<PetName> pets) implements Projection<Integer> {}
                @ProjectionOf(Owner.class)
                record WithOdd(@PK Integer id,
                               @Projected(value = "extra.owner", through = Odd.class) List<Odd> named,
                               @Projected(through = Odd.class) List<City> cities) implements Projection<Integer> {}
                """);
        assertTrue(compilation.success(), compilation.errors());
    }

    @Test
    void recordFilledByItsCallerIsLeftAlone() throws Exception {
        Compilation compilation = compile("Clinic.java", CLINIC + """
                @ProjectionOf(Owner.class) record OwnerView(@PK Integer id, List<PetName> pets) implements Projection<Integer> {}
                @GenerateMetamodel record OwnerWithScore(@FK OwnerView owner, @Projected(through = Pet.class, joined = true) int score) {}
                """);
        assertTrue(compilation.success(), compilation.errors());
    }

    @Test
    void listThroughAnotherTypeHasNoPath() throws Exception {
        Compilation compilation = compile("Clinic.java", CLINIC + """
                @ProjectionOf(Owner.class) record OwnerName(String name) implements Data {}
                @ProjectionOf(PetType.class)
                record TypeView(@PK Integer id, String name, @Projected(through = Pet.class) List<Owner> owners,
                                @Projected(through = Pet.class, joined = true) List<OwnerName> names) implements Projection<Integer> {}
                """);
        assertTrue(compilation.success(), compilation.errors());
        assertTrue(compilation.generatedSource("TypeView_.java").contains(" name = "));
        assertFalse(compilation.generatedSource("TypeView_.java").contains(" owners = "));
        assertFalse(compilation.generatedSource("TypeView_.java").contains(" names = "));
    }

    @Test
    void typeThatIsNotKnownIsLeftToTheValidation() throws Exception {
        Compilation compilation = compile("Clinic.java", CLINIC + """
                final class Opaque implements Data {}
                @ProjectionOf(PetType.class)
                record ThroughOpaque(@PK Integer id, @Projected(through = Opaque.class) List<Owner> owners) implements Projection<Integer> {}
                """);
        assertTrue(compilation.success(), compilation.errors());
    }

    @Test
    void typeThatDoesNotExistIsReportedByTheCompilerAlone() throws Exception {
        String errors = compile("Clinic.java", CLINIC + """
                @ProjectionOf(PetType.class)
                record ThroughMissing(@PK Integer id, @Projected(through = Missing.class) List<Owner> owners) implements Projection<Integer> {}
                """).errors();
        assertFalse(errors.contains("ThroughMissing.owners"), errors);
    }

    @Test
    void listThatCannotGoThroughTheTypeItNamesIsRejected() throws Exception {
        assertClinicError("""
                sealed interface Animal extends Entity<Integer> permits Cat {}
                record Cat(@PK Integer id, @FK PetType type, @FK Owner owner) implements Animal {}
                record Keyless(@FK PetType type, @FK Owner owner) implements Data {}
                record Handover(@PK Integer id, @FK PetType type, @FK Owner from, @FK Owner to) implements Entity<Integer> {}
                record Empty() {}
                record Odd(@PK Integer id, Empty extra, @FK Owner owner) implements Entity<Integer> {}
                @ProjectionOf(PetType.class) record OnColumn(@PK Integer id, @Projected(through = Pet.class) String name) implements Projection<Integer> {}
                @ProjectionOf(PetType.class)
                record ThroughProjection(@PK Integer id, @Projected(through = PetName.class) List<Owner> owners) implements Projection<Integer> {}
                @ProjectionOf(PetType.class)
                record ThroughSubtype(@PK Integer id, @Projected(through = Cat.class) List<Owner> owners) implements Projection<Integer> {}
                @ProjectionOf(PetType.class)
                record ThroughKeyless(@PK Integer id, @Projected(through = Keyless.class) List<Owner> owners) implements Projection<Integer> {}
                @ProjectionQuery("SELECT id, type_id, owner_id FROM pet")
                record PetLink(@PK Integer id, @FK PetType type, @FK Owner owner) implements Projection<Integer> {}
                @ProjectionOf(PetType.class)
                record ThroughQuery(@PK Integer id, @Projected(through = PetLink.class) List<Owner> owners) implements Projection<Integer> {}
                @ProjectionOf(Owner.class)
                record Unnamed(@PK Integer id, @Projected(through = Transfer.class) List<Owner> buyers) implements Projection<Integer> {}
                @ProjectionOf(Owner.class)
                record UnknownKey(@PK Integer id, @Projected(value = "third", through = Transfer.class) List<Transfer> sales)
                        implements Projection<Integer> {}
                @ProjectionOf(Owner.class)
                record UnknownOddKey(@PK Integer id, @Projected(value = "other", through = Odd.class) List<Odd> odd)
                        implements Projection<Integer> {}
                @ProjectionOf(City.class)
                record NoKeyToParent(@PK Integer id, @Projected(through = Pet.class) List<Owner> owners) implements Projection<Integer> {}
                @ProjectionOf(PetType.class)
                record NoKeyToElement(@PK Integer id, @Projected(through = Pet.class) List<City> cities) implements Projection<Integer> {}
                @ProjectionOf(PetType.class)
                record AmbiguousElement(@PK Integer id, @Projected(through = Handover.class) List<Owner> owners) implements Projection<Integer> {}
                """,
                "OnColumn.name is not a list of rows, so through and joined do not apply to it. Remove them from @Projected.",
                "ThroughProjection.owners cannot go through PetName. The type to go through is a record or data class that maps a table or a query by itself, "
                        + "and not a sealed entity, one of its subtypes or a type with @ProjectionOf.",
                "ThroughSubtype.owners cannot go through Cat. The type to go through is a record or data class",
                "ThroughKeyless.owners cannot go through Keyless, which has no primary key. Declare the key of Keyless with @PK.",
                "ThroughQuery.owners cannot go through PetLink, which reads a query. Declare a list of PetLink instead, or of a projection of it.",
                "Unnamed.buyers is ambiguous: Transfer refers to Owner by more than one foreign key: Transfer.seller, Transfer.buyer. "
                        + "Name the one to follow: @Projected(\"seller\", through = Transfer).",
                "UnknownKey.sales follows the path 'third' from Transfer, but Transfer has no component 'third'.",
                "UnknownOddKey.odd follows the path 'other' from Odd, but Odd has no component 'other'.",
                "NoKeyToParent.owners cannot be read: Pet declares no foreign key to City. Name the path from Pet to the foreign key with "
                        + "@Projected(\"...\").",
                "NoKeyToElement.cities cannot be read: Pet declares no foreign key to City. The list holds rows of the type it goes through, or "
                        + "the rows they refer to.",
                "AmbiguousElement.owners is ambiguous: Handover refers to Owner by more than one foreign key: Handover.from, Handover.to. "
                        + "Declare a list of Handover instead, or of a projection of it, which holds the keys it shows.");
    }

    @Test
    void listThatCannotBeReadIsRejected() throws Exception {
        assertClinicError("""
                sealed interface Animal extends Entity<Integer> permits Cat {}
                record Cat(@PK Integer id, @FK Ref<Owner> owner) implements Animal {}
                @ProjectionOf(Owner.class) record Sealed(@PK Integer id, List<Animal> animals) implements Projection<Integer> {}
                @ProjectionOf(Owner.class) record Subtype(@PK Integer id, List<Cat> cats) implements Projection<Integer> {}
                @ProjectionOf(Owner.class) record Column(@DbColumn("p") List<PetName> pets) implements Projection<Integer> {}
                @ProjectionOf(Owner.class)
                record Ambiguous(@PK Integer id, List<TransferView> transfers) implements Projection<Integer> {}
                @ProjectionOf(Owner.class) record AmbiguousEntity(Integer id, List<Transfer> transfers) implements Data {}
                """,
                "Sealed.animals is a list of Animal. The element of a list is an entity or a projection that is a record or data class, and not a sealed entity or one of its subtypes.",
                "Subtype.cats is a list of Cat. The element of a list is an entity or a projection",
                "Column.pets is a list of PetName, which holds rows of Pet and has no column. Remove @DbColumn.",
                "Column declares the list Column.pets, so it must map its primary key",
                "Ambiguous.transfers is ambiguous: Transfer refers to Owner by more than one foreign key: Transfer.seller, Transfer.buyer. "
                        + "Name the one to follow: @Projected(\"seller\").",
                "AmbiguousEntity.transfers is ambiguous: Transfer refers to Owner by more than one foreign key: Transfer.seller, Transfer.buyer. "
                        + "Name the one to follow: @Projected(\"seller\").");
    }

    @Test
    void listOutsideAProjectionWithASourceIsRejected() throws Exception {
        assertClinicError("""
                record Holder(@PK Integer id, List<Pet> pets) implements Entity<Integer> {}
                @ProjectionOf(Pet.class) record PetData(String name) implements Data {}
                record Holding(@PK Integer id, List<PetData> pets) implements Entity<Integer> {}
                record Joining(@PK Integer id, @Projected(through = Pet.class, joined = true) List<PetName> pets) implements Entity<Integer> {}
                record Sourceless(@PK Integer id, List<PetName> pets) implements Projection<Integer> {}
                record Details(String text, List<Pet> pets) {}
                record Inlining(@PK Integer id, @Inline Details details) implements Entity<Integer> {}
                record Node(String text, @Inline Node next, List<Pet> pets) {}
                record Cyclic(@PK Integer id, @Inline Node node) implements Entity<Integer> {}
                """,
                "Holder.pets holds rows of Pet, which only a projection with @ProjectionOf can have. Declare a List on such a projection, or map it to a column with @Json.",
                "Holding.pets holds rows of PetData, which only a projection with @ProjectionOf can have.",
                "Joining.pets holds rows of PetName, which only a projection with @ProjectionOf can have.",
                "Sourceless.pets holds rows of PetName, which only a projection with @ProjectionOf can have.",
                "Details.pets holds rows of Pet, which only a projection with @ProjectionOf can have.",
                "Node.pets holds rows of Pet, which only a projection with @ProjectionOf can have.");
    }

    @Test
    void rowsAreReadAsAListOnly() throws Exception {
        assertClinicError("""
                @ProjectionOf(Owner.class)
                record Unique(@PK Integer id, java.util.Set<PetName> pets) implements Projection<Integer> {}
                @ProjectionOf(Owner.class)
                record Any(@PK Integer id, @Projected(through = Pet.class, joined = true) java.util.Collection<? extends PetName> pets) implements Data {}
                @ProjectionOf(Owner.class) record Keyed(@PK Integer id, java.util.Map<Integer, PetName> pets) implements Data {}
                @ProjectionOf(Owner.class) record Fixed(@PK Integer id, PetName[] pets) implements Data {}
                record Holder(@PK Integer id, java.util.Set<Pet> pets) implements Entity<Integer> {}
                """,
                "Unique.pets holds rows of PetName, which are read as a List. Declare it as List<PetName>.",
                "Any.pets holds rows of PetName, which are read as a List.",
                "Keyed.pets holds rows of PetName, which are read as a List.",
                "Fixed.pets holds rows of PetName, which are read as a List.",
                "Holder.pets holds rows of Pet, which only a projection with @ProjectionOf can have.");
    }

    @Test
    void listThatIsAColumnOrIsFilledByTheCallerIsLeftAlone() throws Exception {
        Compilation compilation = compile("Clinic.java", CLINIC + """
                class PetsConverter implements Converter<String, List<Pet>> {
                    public String toDatabase(List<Pet> value) { return null; }
                    public List<Pet> fromDatabase(String value) { return null; }
                }
                record Litter(List<Pet> pets) {}
                class LitterConverter implements Converter<String, Litter> {
                    public String toDatabase(Litter value) { return null; }
                    public Litter fromDatabase(String value) { return null; }
                }
                record Columns(@PK Integer id, @Json List<Pet> json, @Convert(converter = PetsConverter.class) List<Pet> converted,
                               @Convert(converter = LitterConverter.class) Litter litter) implements Entity<Integer> {}
                @ProjectionOf(Columns.class)
                record ColumnsView(@PK Integer id, List<Pet> json) implements Projection<Integer> {}
                record Values(@PK Integer id, @Json java.util.Set<String> tags, @Json java.util.Map<String, Pet> pets, byte[] image)
                        implements Entity<Integer> {}
                record Filled(@FK Owner owner, List<Pet> pets) implements Data {}
                """);
        assertFalse(compilation.errors().contains("is a list of"), compilation.errors());
        assertFalse(compilation.errors().contains("holds rows of"), compilation.errors());
    }

    @Test
    void joinedIsRejectedWhereItCannotApply() throws Exception {
        assertClinicError("""
                record Plain(@PK Integer id, @Projected(through = Pet.class, joined = true) String name) implements Entity<Integer> {}
                @ProjectionOf(Owner.class)
                record Column(@PK Integer id, @Projected(through = Pet.class, joined = true) @Json List<PetName> pets) implements Projection<Integer> {}
                @ProjectionOf(Owner.class)
                record Twice(@PK Integer id,
                             @Projected(through = Pet.class, joined = true) List<PetName> pets,
                             @Projected(through = Pet.class, joined = true) List<PetName> others) implements Projection<Integer> {}
                """,
                "Plain.name is not a component of a projection with @ProjectionOf, so @Projected does not apply to it. Remove @Projected.",
                "Column.pets is not a list of rows, so through and joined do not apply to it.",
                "Twice.pets and Twice.others are joined to the same rows of Twice, and would multiply each other's rows.");
    }

    /** A data class reaches the processor as a class whose constructor carries the annotations of its properties. */
    private void writeKotlinAnnotations() throws Exception {
        Path kotlin = Files.createDirectories(tempDir.resolve("sourcepath").resolve("kotlin"));
        Files.writeString(kotlin.resolve("Metadata.java"), "package kotlin; public @interface Metadata {}");
        Files.writeString(Files.createDirectories(kotlin.resolve("jvm")).resolve("JvmRecord.java"),
                "package kotlin.jvm; public @interface JvmRecord {}");
    }

    @Test
    void kotlinClassIsCheckedByItsConstructor() throws Exception {
        writeKotlinAnnotations();
        assertClinicError("""
                @kotlin.Metadata @kotlin.jvm.JvmRecord @ProjectionOf(Owner.class)
                final class Twice implements Projection<Integer> {
                    private final int id;
                    private final List<? extends PetName> pets;
                    private final List<? extends PetName> others;
                    Twice(@PK int id, @Projected(through = Pet.class, joined = true) List<? extends PetName> pets, @Projected(through = Pet.class, joined = true) List<? extends PetName> others) {
                        this.id = id;
                        this.pets = pets;
                        this.others = others;
                    }
                    int component1() { return id; }
                }
                @kotlin.Metadata @kotlin.jvm.JvmRecord @ProjectionOf(Owner.class)
                final class Keyless implements Projection<Integer> {
                    private final List<? extends PetName> pets;
                    Keyless(List<? extends PetName> pets) {
                        this.pets = pets;
                    }
                    List<? extends PetName> component1() { return pets; }
                }
                """,
                "Twice.pets and Twice.others are joined to the same rows of Twice, and would multiply each other's rows.",
                "Keyless declares the list Keyless.pets, so it must map its primary key");
    }

    @Test
    void fieldOfAKotlinClassThatItsConstructorDoesNotTakeIsNoComponent() throws Exception {
        writeKotlinAnnotations();
        String errors = compile("Clinic.java", CLINIC + """
                @kotlin.Metadata @kotlin.jvm.JvmRecord
                final class Holder implements Entity<Integer> {
                    static final List<Pet> NONE = List.of();
                    private final int id;
                    private final List<Pet> cached = List.of();
                    Holder(@PK int id) {
                        this.id = id;
                    }
                    int component1() { return id; }
                }
                @ProjectionOf(Holder.class) record HolderView(@PK Integer id) implements Projection<Integer> {}
                """).errors();
        assertFalse(errors.contains("which only a projection"), errors);
        assertFalse(errors.contains("HolderView"), errors);
    }

    /** A class compiled without the names of its constructor parameters. */
    @Test
    void kotlinClassWhoseComponentsAreNotKnownIsLeftToTheRuntime() throws Exception {
        writeKotlinAnnotations();
        String errors = compile("Clinic.java", CLINIC + """
                @kotlin.Metadata
                final class Puppy implements Entity<Integer> {
                    private final int id;
                    private final Owner owner;
                    Puppy(int p0, Owner p1) {
                        this.id = p0;
                        this.owner = p1;
                    }
                    int component1() { return id; }
                }
                @ProjectionOf(Puppy.class) record PuppyView(@PK Integer id) implements Projection<Integer> {}
                @kotlin.Metadata
                final class Origin {
                    private final Owner breeder;
                    Origin(Owner p0) {
                        this.breeder = p0;
                    }
                    Owner component1() { return breeder; }
                }
                record Kitten(@PK Integer id, Origin origin) implements Entity<Integer> {}
                @ProjectionOf(Kitten.class) record KittenView(@PK Integer id) implements Projection<Integer> {}
                @ProjectionOf(Owner.class)
                record OwnerView(@PK Integer id, List<PuppyView> puppies, List<KittenView> kittens) implements Projection<Integer> {}
                """).errors();
        assertFalse(errors.contains("PuppyView.id"), errors);
        assertFalse(errors.contains("OwnerView."), errors);
    }

    @Test
    void listThatReadsItselfOrIsPartOfAnotherRowIsRejected() throws Exception {
        assertClinicError("""
                @ProjectionOf(Owner.class) record Keeper(@PK Integer id, List<Kept> pets) implements Projection<Integer> {}
                @ProjectionOf(Pet.class) record Kept(@PK Integer id, @FK Keeper owner) implements Projection<Integer> {}
                @ProjectionOf(City.class) record Town(@PK Integer id, List<Keeper> owners) implements Projection<Integer> {}
                """,
                "Keeper reads itself without end: Keeper.pets -> Kept.owner -> Keeper.",
                "Kept.owner refers to Keeper, which has a list.");
    }
}
