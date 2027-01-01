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
package st.orm.core.template.impl;

import static java.util.Objects.requireNonNull;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static st.orm.core.template.TemplateString.raw;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.lang.ref.WeakReference;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import st.orm.Data;
import st.orm.core.spi.DefaultSqlDialect;
import st.orm.core.spi.ORMReflection;
import st.orm.core.spi.Providers;
import st.orm.core.template.SqlTemplate;
import st.orm.spi.QueryContext.ExecutionKind;
import st.orm.spi.SqlOperation;
import st.orm.spi.StatementOrigin;

/**
 * Verifies that the static type-keyed caches do not pin an entity class or its class loader: after a class loaded
 * through a discardable class loader has populated the reflection, metamodel and validation caches, dropping the
 * loader must make the class collectable. A compiled statement can refer to the classes of an application and is held
 * softly, so it lets them go when the JVM needs the memory.
 */
class StaticCacheUnloadingTest {

    @Test
    void entityClassUnloadsAfterPopulatingCaches() throws Exception {
        awaitCollected(populateCaches());
    }

    @Test
    void compiledStatementsReleaseTheEntityLoader() throws Exception {
        var application = compileStatement();
        SoftReferences.clear();
        awaitCollected(application);
    }

    @Test
    void theCacheKeyReleasesTheResolver() throws Exception {
        var application = compileWithResolver();
        SoftReferences.clear();
        awaitCollected(application);
    }

    /** An application can start before the one it replaces is collected, and then uses the same cache. */
    @Test
    void compiledStatementsReleaseTheEntityLoaderWhileAnotherApplicationRuns() throws Exception {
        var stopped = compileStatement();
        var type = loadUser();
        var template = SqlTemplate.PS.withDialect(new DefaultSqlDialect());
        var query = raw("SELECT \0 FROM \0", type, type);
        assertSame(type, template.process(query).dataType().orElseThrow());
        SoftReferences.clear();
        awaitCollected(stopped);
        assertSame(type, template.process(query).dataType().orElseThrow());
    }

    /** A template is cheap to create, so an application can create one per call. */
    @Test
    void aCompiledStatementOutlivesItsTemplate() throws Exception {
        var query = raw("SELECT \0 FROM \0", UnloadableUser.class, UnloadableUser.class);
        var statement = SqlTemplate.PS.withDialect(new DefaultSqlDialect()).process(query).statement();
        System.gc();
        assertSame(statement, SqlTemplate.PS.withDialect(new DefaultSqlDialect()).process(query).statement());
    }

    /** The keys of the repeats that carried advice are kept in static state. */
    @Test
    void theKeyOfARepeatedFetchReleasesTheEntity() throws Exception {
        var type = new WeakReference<>(loadUser());
        var key = repeatedFetchOf(type.get());
        awaitCollected(type);
        assertEquals(repeatedFetchOf(UnloadableUser.class), key);
    }

    private static Repeats.ShapeAtSite repeatedFetchOf(Class<?> type) {
        @SuppressWarnings("unchecked")
        var context = new QueryImpl.QueryContextImpl(SqlOperation.SELECT, false, (Class<? extends Data>) type,
                ExecutionKind.QUERY, "SQL", StatementOrigin.FETCH, 7, true, null, true, null, false, null, null, null);
        var repeats = new Repeats(false);
        long second = 1_000_000_000;
        for (int i = 0; i < Advice.REPEAT_THRESHOLD; i++) {
            repeats.observed(1, context.operation(), i * second, (i + 1) * second);
            repeats.record(context, i * second, (i + 1) * second, 1, true, true, 1, "site");
        }
        return requireNonNull(repeats.advisories(true).getFirst().key());
    }

    private static void awaitCollected(WeakReference<?> reference) throws InterruptedException {
        for (int attempt = 0; attempt < 200; attempt++) {
            if (reference.refersTo(null)) {
                return;
            }
            System.gc();
            Thread.sleep(10);
        }
        fail("A static cache still pins the entity class or its loader.");
    }

    private WeakReference<ClassLoader> compileStatement() throws Exception {
        var type = loadUser();
        // The global template has already used the same configuration as this application.
        SqlTemplate.PS.process(raw("SELECT 1"));
        var template = SqlTemplate.PS.withDialect(new DefaultSqlDialect());
        var query = raw("SELECT \0 FROM \0", type, type);
        var sql = template.process(query);
        assertSame(type, sql.dataType().orElseThrow());
        assertSame(sql.statement(), template.process(query).statement());
        return new WeakReference<>(type.getClassLoader());
    }

    private WeakReference<ClassLoader> compileWithResolver() throws Exception {
        var type = loadUser();
        // Only the resolver captures the application class, not the statement.
        var template = SqlTemplate.PS.withTableAliasResolver((table, counter) -> type.getSimpleName() + counter);
        template.process(raw("SELECT 1"));
        return new WeakReference<>(type.getClassLoader());
    }

    private Class<?> loadUser() throws ClassNotFoundException {
        var loader = new ChildFirstClassLoader(UnloadableUser.class.getName(), getClass().getClassLoader());
        Class<?> duplicate = Class.forName(UnloadableUser.class.getName(), true, loader);
        assertNotSame(UnloadableUser.class, duplicate);
        return duplicate;
    }

    /**
     * Loads {@link UnloadableUser} a second time through a child-first loader, drives the loaded class through the
     * cache-backed entry points, and returns a weak reference to it without retaining anything else.
     */
    private WeakReference<Class<?>> populateCaches() throws Exception {
        Class<?> duplicate = loadUser();

        // Reflection caches: record type, canonical constructor, primary key field and accessors.
        ORMReflection reflection = Providers.getORMReflection();
        assertTrue(reflection.findRecordType(duplicate).isPresent());
        Object user = duplicate.getDeclaredConstructor(Integer.class, String.class).newInstance(1, "Alice");
        assertEquals(1, reflection.getId((Data) user));
        assertEquals("Alice", reflection.getRecordValue(user, 1));
        assertFalse(reflection.isDefaultValue(user));
        assertEquals(Integer.class, RefJsonSupport.pkType(duplicate));

        @SuppressWarnings("unchecked")
        var dataType = (Class<? extends Data>) duplicate;

        // Metamodel caches: root metamodel and path-based metamodel.
        assertNotNull(MetamodelFactory.root(dataType));
        assertNotNull(MetamodelFactory.canonical(MetamodelFactory.of(dataType, "name")));

        // Validation and sealed pattern caches.
        assertDoesNotThrow(() -> RecordValidation.validateDataType(dataType, true));
        assertEquals(Optional.empty(), RecordReflection.detectSealedPattern(duplicate));

        return new WeakReference<>(duplicate);
    }

    /**
     * Loads the entity and its generated metamodel together so both refer to the same class. All other classes
     * resolve through the parent as usual.
     */
    private static final class ChildFirstClassLoader extends ClassLoader {
        private final String className;

        ChildFirstClassLoader(String className, ClassLoader parent) {
            super(parent);
            this.className = className;
        }

        @Override
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            if (!name.equals(className) && !name.startsWith(className + "$Metamodel")) {
                return super.loadClass(name, resolve);
            }
            synchronized (getClassLoadingLock(name)) {
                Class<?> loaded = findLoadedClass(name);
                if (loaded == null) {
                    byte[] bytes = readClassBytes(name);
                    loaded = defineClass(name, bytes, 0, bytes.length);
                }
                if (resolve) {
                    resolveClass(loaded);
                }
                return loaded;
            }
        }

        private byte[] readClassBytes(String name) throws ClassNotFoundException {
            String resource = name.replace('.', '/') + ".class";
            try (InputStream in = getParent().getResourceAsStream(resource)) {
                if (in == null) {
                    throw new ClassNotFoundException(name);
                }
                return in.readAllBytes();
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
    }
}
