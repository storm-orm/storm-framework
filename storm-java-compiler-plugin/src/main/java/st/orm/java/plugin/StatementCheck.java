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
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.NewArrayTree;
import com.sun.source.util.JavacTask;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreePathScanner;
import com.sun.source.util.Trees;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import javax.lang.model.element.Element;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.PrimitiveType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import org.jspecify.annotations.Nullable;
import st.orm.java.plugin.TemplateRewriter.Template;
import st.orm.java.plugin.TemplateRewriter.Text;
import st.orm.plugin.TemplateStatement;

/**
 * Checks the templates that are passed directly to {@code query(...)}, which hold a complete SQL statement.
 *
 * <p>The type of a value tells whether it can add a parenthesis or a quote of its own. The check therefore runs once
 * the compiler has resolved the types of a class, on the calls that {@link TemplateRewriter} rewrote before that.</p>
 *
 * @since 1.17
 */
final class StatementCheck {

    private static final String PACKAGE = "st.orm.template";
    private static final String METHOD = "query";

    private final JavacTask task;
    private final Trees trees;

    /** The rewritten calls, for as long as the compiler holds their trees. */
    private final Map<MethodInvocationTree, Template> templates = new WeakHashMap<>();

    StatementCheck(JavacTask task, Trees trees) {
        this.task = task;
        this.trees = trees;
    }

    /**
     * Adds rewritten calls, which are checked with the class that holds them.
     *
     * @param rewritten the SQL text of each call.
     */
    void add(Map<MethodInvocationTree, Template> rewritten) {
        templates.putAll(rewritten);
    }

    /**
     * Checks the statements of a class whose types are resolved.
     *
     * @param unit the compilation unit of the class.
     * @param type the class.
     */
    void check(CompilationUnitTree unit, TypeElement type) {
        TreePath path = templates.isEmpty() ? null : trees.getPath(type);
        if (path != null) {
            new Scanner(unit).scan(path, null);
        }
    }

    private final class Scanner extends TreePathScanner<@Nullable Void, @Nullable Void> {
        private final CompilationUnitTree unit;

        private Scanner(CompilationUnitTree unit) {
            this.unit = unit;
        }

        @Override
        public @Nullable Void visitMethodInvocation(MethodInvocationTree node, @Nullable Void unused) {
            if (node.getArguments().size() == 1
                    && node.getArguments().get(0) instanceof MethodInvocationTree argument
                    && templates.get(argument) instanceof Template template
                    && isQuery(trees.getElement(getCurrentPath()))) {
                check(template, new TreePath(getCurrentPath(), argument), argument);
            }
            return super.visitMethodInvocation(node, unused);
        }

        private void check(Template template, TreePath path, MethodInvocationTree call) {
            NewArrayTree array = (NewArrayTree) call.getArguments().get(1);
            TreePath arrayPath = new TreePath(path, array);
            List<? extends ExpressionTree> values = array.getInitializers();
            TemplateStatement statement = new TemplateStatement();
            for (int index = 0; index < template.fragments().size(); index++) {
                for (Text text : template.fragments().get(index)) {
                    statement.addText(text.sql(), text.start(), text.end());
                }
                if (index < values.size()) {
                    List<String> names = new ArrayList<>();
                    addTypeNames(trees.getTypeMirror(new TreePath(arrayPath, values.get(index))), names);
                    statement.addValue(names);
                }
            }
            statement.findProblem(template.source()).ifPresent(problem ->
                    TemplateRewriter.error(task, trees, unit, problem.offset(), problem.message()));
        }
    }

    /** Checks whether a called method is the {@code query} of a type in Storm's template package. */
    private boolean isQuery(Element element) {
        // A method that is not found resolves to an element of another kind.
        return element instanceof ExecutableElement method
                && method.getSimpleName().contentEquals(METHOD)
                && task.getElements().getPackageOf(method).getQualifiedName().contentEquals(PACKAGE);
    }

    /** Adds the qualified name of a type and then those of its supertypes; a type that names no class adds none. */
    private void addTypeNames(TypeMirror type, List<String> names) {
        if (type instanceof PrimitiveType primitive) {
            addTypeNames(task.getTypes().boxedClass(primitive).asType(), names);
        } else if (type.getKind() == TypeKind.DECLARED) {
            names.add(((TypeElement) ((DeclaredType) type).asElement()).getQualifiedName().toString());
            task.getTypes().directSupertypes(type).forEach(supertype -> addTypeNames(supertype, names));
        } else if (type.getKind() == TypeKind.ARRAY) {
            names.add(type.toString());
        }
    }
}
