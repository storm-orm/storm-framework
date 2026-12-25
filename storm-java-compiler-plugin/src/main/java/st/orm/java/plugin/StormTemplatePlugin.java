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
package st.orm.java.plugin;

import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.util.JavacTask;
import com.sun.source.util.Plugin;
import com.sun.source.util.TaskEvent;
import com.sun.source.util.TaskListener;
import com.sun.source.util.Trees;
import java.util.List;
import java.util.function.Predicate;
import javax.tools.Diagnostic;
import st.orm.java.plugin.TemplateCalls.Call;

/**
 * Compiler plugin that turns the argument of {@code Templates.sql(String)} into a SQL template.
 *
 * <p>Inside {@code sql(...)}, a string literal is SQL text and may hold {@code ${expression}} holes. Each hole, and
 * every operand of the {@code +} chain that is not a string literal, is a value of the template. A parenthesized
 * operand is one value.</p>
 *
 * <pre>{@code
 * orm.query(sql("""
 *         SELECT ${User.class}
 *         FROM ${User.class}
 *         WHERE ${User_.city.name} = ${name}"""));
 *
 * users.select().where(sql(User_.name + " = " + name));
 * }</pre>
 *
 * <p>The plugin rewrites each call after the file is parsed and before names are resolved. The fragments and the
 * values become separate arguments, so the compiler resolves and type-checks the expression of a hole like any other
 * expression, and no value is ever concatenated into the SQL.</p>
 *
 * <p>A value that is bound inside a SQL string literal is an error. So is a parenthesis, quote or comment that a
 * template passed directly to {@code query(...)} leaves open. Both are checked once the types of the values are
 * known.</p>
 *
 * <p>The plugin starts on its own when it is on the annotation processor path. Rewriting goes through the compiler's
 * syntax tree, so the JVM that runs the compiler exports the packages listed in {@link #REQUIRED_PACKAGES} with
 * {@code --add-exports=jdk.compiler/<package>=ALL-UNNAMED}. A file that does not call {@code sql(...)} needs none of
 * them.</p>
 *
 * @since 1.17
 */
public final class StormTemplatePlugin implements Plugin {

    /** The packages of {@code jdk.compiler} that the plugin rewrites the syntax tree through. */
    static final List<String> REQUIRED_PACKAGES = List.of(
            "com.sun.tools.javac.api",
            "com.sun.tools.javac.code",
            "com.sun.tools.javac.parser",
            "com.sun.tools.javac.tree",
            "com.sun.tools.javac.util");

    private final Predicate<String> exported;

    /** Creates the plugin; the compiler calls this through the service loader. */
    public StormTemplatePlugin() {
        this(StormTemplatePlugin::isExported);
    }

    /**
     * Creates the plugin with its own view of the packages the compiler exports.
     *
     * @param exported tells whether a package of {@code jdk.compiler} is exported to the plugin.
     */
    StormTemplatePlugin(Predicate<String> exported) {
        this.exported = exported;
    }

    @Override
    public String getName() {
        return "StormTemplates";
    }

    @Override
    public boolean autoStart() {
        return true;
    }

    @Override
    public void init(JavacTask task, String... args) {
        Trees trees = Trees.instance(task);
        TemplateCheck templateCheck = new TemplateCheck(task, trees);
        task.addTaskListener(new TaskListener() {
            private boolean reported;

            @Override
            public void finished(TaskEvent event) {
                if (event.getKind() == TaskEvent.Kind.ANALYZE) {
                    templateCheck.check(event.getCompilationUnit(), event.getTypeElement());
                }
                if (event.getKind() != TaskEvent.Kind.PARSE) {
                    return;
                }
                CompilationUnitTree unit = event.getCompilationUnit();
                TemplateCalls templateCalls = TemplateCalls.of(unit);
                List<Call> calls = templateCalls.find(unit, false);
                if (calls.isEmpty()) {
                    return;
                }
                List<String> missing = REQUIRED_PACKAGES.stream().filter(exported.negate()).toList();
                if (missing.isEmpty()) {
                    templateCheck.add(TemplateRewriter.rewrite(task, trees, unit, templateCalls, calls));
                } else if (!reported) {
                    // One error names the remedy for the whole build; repeating it per call would bury it.
                    reported = true;
                    String message = missingExports(missing);
                    trees.printMessage(Diagnostic.Kind.ERROR, message, calls.get(0).invocation(), unit);
                }
            }
        });
    }

    private static boolean isExported(String packageName) {
        Module compiler = ModuleLayer.boot().findModule("jdk.compiler").orElseThrow();
        return compiler.isExported(packageName, StormTemplatePlugin.class.getModule());
    }

    private static String missingExports(List<String> missing) {
        StringBuilder message = new StringBuilder("Storm rewrites sql(...) through the compiler's syntax tree, ")
                .append("which the JVM that runs the compiler does not export to the plugin. ")
                .append("Start that JVM with:");
        for (String packageName : missing) {
            message.append(" --add-exports=jdk.compiler/").append(packageName).append("=ALL-UNNAMED");
        }
        return message.append(". See https://orm.st/string-templates for setup instructions.").toString();
    }
}
