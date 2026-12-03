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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import clinic.Missing$Nested;
import clinic.ReportRepository$DefaultImpls$lookUpAll$$inlined$map$1;
import clinic.ReportService$run$$inlined$map$1;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import st.orm.core.template.impl.CallSiteCapture.BuiltBy;
import st.orm.spi.QueryContext.ExecutionKind;
import st.orm.spi.SqlOperation;
import st.orm.spi.StatementOrigin;

/**
 * A call site names the application frame that caused the execution: a class Kotlin copies for an inline function
 * counts as the library's code where its file is not its class's own, and as the repository's where its top-level
 * class is a repository, named by the method it was copied into. The fixtures take those shapes in Java, which allows
 * {@code $} in a class name, so the walk is tested without a Kotlin compiler.
 */
class CallSiteCaptureTest {

    /** Runs the work on a thread of its own, whose stack holds no application frame beyond the work's. */
    private static <T> T onBareThread(Supplier<T> work) throws InterruptedException {
        var result = new AtomicReference<T>();
        var thread = new Thread(() -> result.set(work.get()));
        thread.start();
        thread.join();
        return result.get();
    }

    @Test
    void aRepositoryCopyIsNamedByTheMethodItWasCopiedIntoThroughTheCaller() {
        var site = ReportRepository$DefaultImpls$lookUpAll$$inlined$map$1.emit(CallSiteCapture::callSite);
        assertTrue(site != null && site.endsWith(" -> ReportRepository.lookUpAll"), site);
    }

    @Test
    void aRepositoryCopyWithNoCallerAfterItIsNamedAlone() throws InterruptedException {
        assertEquals("ReportRepository.lookUpAll", onBareThread(
                () -> ReportRepository$DefaultImpls$lookUpAll$$inlined$map$1.emit(CallSiteCapture::callSite)));
    }

    @Test
    void aLibrarysInlineCopyIsPlumbingNamedOnlyWhereNothingElseIs() throws InterruptedException {
        var site = onBareThread(() -> ReportService$run$$inlined$map$1.emit(CallSiteCapture::callSite));
        assertTrue(site != null && site.startsWith("ReportService$run$$inlined$map$1.java:"), site);
        // On a stack with a caller after it, the copy steps aside for the caller.
        var withCaller = ReportService$run$$inlined$map$1.emit(CallSiteCapture::callSite);
        assertTrue(withCaller != null && !withCaller.startsWith("ReportService$"), withCaller);
    }

    @Test
    void aClassNestedInATopLevelClassThatDoesNotLoadIsTheApplicationsOwn() throws InterruptedException {
        var site = onBareThread(() -> Missing$Nested.call(CallSiteCapture::callSite));
        assertTrue(site != null && site.startsWith("Missing$Nested.java:"), site);
    }

    @Test
    void aLaunchFromPlumbingEndToEndCarriesTheInnermostPlumbingFrame() throws InterruptedException {
        // A transaction begun from a declared database layer, with nothing of the application beyond it, still
        // carries a site: the plumbing's innermost frame, as a statement on such a stack is named.
        var site = onBareThread(() -> ReportService$run$$inlined$map$1.emit(CallSiteCapture::captureCallSite));
        assertTrue(site != null && site.startsWith("ReportService$run$$inlined$map$1.java:"), site);
    }

    @Test
    void theFramesUpToTheSiteAreAskedForTheirFlagsAndNoneBeyondIt() {
        var read = new ArrayList<String>();
        var captured = Missing$Nested.call(() -> CallSiteCapture.captureCallSite(frame -> {
            read.add(frame.getClassName());
            return 0;
        }));
        assertTrue(captured.site() != null && captured.site().startsWith("Missing$Nested.java:"), captured.site());
        assertEquals(0, captured.flags());
        // The frame the site names is the last one read: its callers may be off the stack once something suspends.
        assertEquals(Missing$Nested.class.getName(), read.getLast());
        // What the frames read flag is joined.
        assertEquals(3, Missing$Nested.call(() -> CallSiteCapture.captureCallSite(
                frame -> frame.getDeclaringClass() == Missing$Nested.class ? 1 : 2)).flags());
        assertEquals(0, Missing$Nested.call(() -> CallSiteCapture.captureCallSite(frame -> frame.getMethodName()
                .equals("theFramesUpToTheSiteAreAskedForTheirFlagsAndNoneBeyondIt") ? 1 : 0)).flags());
    }

    @Test
    void everyFrameIsAskedWhereTheStackHoldsNoSite() throws InterruptedException {
        var read = new ArrayList<String>();
        var captured = onBareThread(() -> CallSiteCapture.captureCallSite(frame -> {
            read.add(frame.getMethodName());
            return 0;
        }));
        assertNull(captured.site());
        assertEquals("run", read.getLast());
    }

    @Test
    void aStatementsCallSiteComesWithTheFlagsOfTheFramesUpToIt() {
        var captured = Missing$Nested.call(() -> CallSiteCapture.callSite(null,
                frame -> frame.getDeclaringClass() == Missing$Nested.class ? 1 : 0));
        assertTrue(captured.site() != null && captured.site().startsWith("Missing$Nested.java:"), captured.site());
        assertEquals(1, captured.flags());
    }

    private static QueryImpl.QueryContextImpl builtBy(@Nullable BuiltBy builtBy) {
        return new QueryImpl.QueryContextImpl(SqlOperation.SELECT, false, null, ExecutionKind.QUERY, "SQL",
                StatementOrigin.DIRECT, 1, false, null, true, null, false, builtBy, null, null);
    }

    /** Runs the work while the advice log reports, which is what makes a flow carry the repository that built it. */
    private static <T> T whileAdviceIsReported(Supplier<T> work) {
        var logger = (Logger) LoggerFactory.getLogger("st.orm.sql.advice");
        var level = logger.getLevel();
        logger.setLevel(Level.INFO);
        AdviceLog.reset();
        try {
            return work.get();
        } finally {
            logger.setLevel(level);
        }
    }

    @Test
    void aFlowCarriesTheRepositoryThatBuiltItWithWhatItsFramesFlagged() {
        // Captured where the repository method builds the flow, while the method is on the stack.
        var builtBy = whileAdviceIsReported(() ->
                ReportRepository$DefaultImpls$lookUpAll$$inlined$map$1.emit(CallSiteCapture::captureRepository));
        assertEquals("ReportRepository.lookUpAll", Objects.requireNonNull(builtBy).repository());
        // Nothing is carried where no repository builds the flow.
        assertNull(whileAdviceIsReported(() -> Missing$Nested.call(CallSiteCapture::captureRepository)));
        // Bound while the flow opens its statement, and unbound again, around a flow that opens another.
        var carried = new BuiltBy("ReportRepository.lookUpAll", 4);
        assertNull(CallSiteCapture.builtBy());
        assertEquals(carried, CallSiteCapture.withRepository(carried, () -> {
            assertEquals(builtBy, CallSiteCapture.withRepository(builtBy, CallSiteCapture::builtBy));
            assertEquals(carried, CallSiteCapture.withRepository(null, CallSiteCapture::builtBy));
            return CallSiteCapture.builtBy();
        }));
        assertNull(CallSiteCapture.builtBy());
        // Where the flow is collected, after the method returned, its statement is reported under the collector
        // and that repository method, and what the method's frames flagged counts beside the collector's.
        var captured = Missing$Nested.call(() -> CallSiteCapture.callSite(builtBy(carried),
                frame -> frame.getDeclaringClass() == Missing$Nested.class ? 1 : 0));
        assertTrue(Objects.requireNonNull(captured.site()).endsWith(" -> ReportRepository.lookUpAll"),
                captured.site());
        assertEquals(5, captured.flags());
    }

    @Test
    void noRepositoryIsCarriedWhileNoLogNamesCallSites() {
        assertTrue(whileAdviceIsReported(AdviceLog::reportsAny));
        var logger = (Logger) LoggerFactory.getLogger("st.orm.sql.advice");
        var level = logger.getLevel();
        logger.setLevel(Level.OFF);
        try {
            assertFalse(AdviceLog.reportsAny());
            assertNull(ReportRepository$DefaultImpls$lookUpAll$$inlined$map$1.emit(CallSiteCapture::captureRepository));
        } finally {
            logger.setLevel(level);
        }
    }

    @Test
    void theCarriedLaunchSiteStandsInForACallerTheStackLost() throws InterruptedException {
        // Nothing to carry: a launch with no application frame on its stack carries none.
        assertNull(onBareThread(CallSiteCapture::captureCallSite));
        var site = onBareThread(() -> {
            CallSiteCapture.callSiteHint().set("Launcher.kt:12");
            try {
                return ReportRepository$DefaultImpls$lookUpAll$$inlined$map$1.emit(CallSiteCapture::callSite);
            } finally {
                CallSiteCapture.callSiteHint().remove();
            }
        });
        assertEquals("Launcher.kt:12 -> ReportRepository.lookUpAll", site);
    }

    @Test
    void anApplicationPackageUnderStOrmIsTheApplicationsOwn() {
        assertFalse(CallSiteCapture.isInfrastructure("st.orm.demo.imdb.MovieCollectionService"));
        assertFalse(CallSiteCapture.isInfrastructure("st.orm.demo.imdb.RatingRepository$DefaultImpls"));
        assertTrue(CallSiteCapture.isInfrastructure("st.orm.Ref"));
        assertTrue(CallSiteCapture.isInfrastructure("st.orm.core.template.impl.QueryImpl"));
        assertTrue(CallSiteCapture.isInfrastructure("st.orm.repository.impl.EntityRepositoryImpl"));
        assertTrue(CallSiteCapture.isInfrastructure("st.orm.spi.postgresql.PostgreSQLSqlDialect"));
    }

    @Test
    void aNativeImagesOwnClassesArePlatform() {
        assertTrue(CallSiteCapture.isInfrastructure("com.oracle.svm.core.thread.PlatformThreads"));
        assertTrue(CallSiteCapture.isInfrastructure(
                "com.oracle.svm.core.methodhandles.Target_java_lang_invoke_MethodHandle"));
    }

    /**
     * Every package a Storm module ships under {@code st.orm} counts as Storm's own, so a module that adds a package
     * outside the known ones fails here rather than naming its frames as the application's.
     */
    @Test
    void everyPackageStormShipsIsStormsOwn() throws IOException {
        List<String> missing = new ArrayList<>();
        int packages = 0;
        try (Stream<Path> modules = Files.list(Path.of(".."))) {
            for (var module : modules.filter(Files::isDirectory).toList()) {
                var main = module.resolve("src/main");
                if (!Files.isDirectory(main)) {
                    continue;
                }
                try (Stream<Path> sources = Files.walk(main)) {
                    for (var source : sources.filter(path -> {
                        var name = path.getFileName().toString();
                        return name.endsWith(".java") || name.endsWith(".kt");
                    }).toList()) {
                        var relative = source.toString().replace('\\', '/');
                        int root = relative.indexOf("/st/orm/");
                        if (root < 0) {
                            continue;
                        }
                        var className = relative.substring(root + 1, relative.lastIndexOf('.')).replace('/', '.');
                        packages++;
                        if (!CallSiteCapture.isStorm(className)) {
                            missing.add(className);
                        }
                    }
                }
            }
        }
        assertTrue(packages > 0, "no Storm sources found from " + Path.of("..").toAbsolutePath());
        assertEquals(List.of(), missing);
    }
}
