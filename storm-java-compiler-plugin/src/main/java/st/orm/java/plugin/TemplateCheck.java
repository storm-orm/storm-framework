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
import com.sun.source.tree.Tree;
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
import javax.tools.Diagnostic;
import org.jspecify.annotations.Nullable;
import st.orm.java.plugin.TemplateRewriter.Template;
import st.orm.java.plugin.TemplateRewriter.Text;
import st.orm.plugin.TemplateSql;

/**
 * Checks the SQL text of the templates of a class.
 *
 * <p>The type of a value tells whether it is bound, and whether it can add a parenthesis or a quote of its own. The
 * check therefore runs once the compiler has resolved the types of a class, on the calls that
 * {@link TemplateRewriter} rewrote before that. A template that is passed directly to {@code query(...)} holds a
 * complete SQL statement and is also checked for what it leaves open.</p>
 *
 * @since 1.17
 */
final class TemplateCheck {

    private static final String PACKAGE = "st.orm.template";
    private static final String METHOD = "query";

    private final JavacTask task;
    private final Trees trees;

    /** The rewritten calls, for as long as the compiler holds their trees. */
    private final Map<MethodInvocationTree, Template> templates = new WeakHashMap<>();

    TemplateCheck(JavacTask task, Trees trees) {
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
     * Checks the templates of a class whose types are resolved.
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
            if (templates.get(node) instanceof Template template) {
                check(template, node);
            }
            return super.visitMethodInvocation(node, unused);
        }

        private void check(Template template, MethodInvocationTree call) {
            NewArrayTree array = (NewArrayTree) call.getArguments().get(1);
            TreePath arrayPath = new TreePath(getCurrentPath(), array);
            List<? extends ExpressionTree> values = array.getInitializers();
            TemplateSql sql = new TemplateSql();
            for (int index = 0; index < template.fragments().size(); index++) {
                for (Text text : template.fragments().get(index)) {
                    sql.addText(text.sql(), text.start(), text.end());
                }
                if (index < values.size()) {
                    List<String> names = new ArrayList<>();
                    addTypeNames(trees.getTypeMirror(new TreePath(arrayPath, values.get(index))), names);
                    Tree site = template.sites().get(index);
                    sql.addValue(names).ifPresent(message ->
                            trees.printMessage(Diagnostic.Kind.ERROR, message, site, unit));
                }
            }
            if (isStatement(getCurrentPath())) {
                sql.findProblem(template.source()).ifPresent(problem ->
                        TemplateRewriter.error(task, trees, unit, problem.offset(), problem.message()));
            }
        }
    }

    /** Checks whether a template is the only argument of a {@code query} call, which makes it a complete statement. */
    private boolean isStatement(TreePath template) {
        TreePath parent = template.getParentPath();
        // A call that is the parent of another call holds it as an argument.
        return parent.getLeaf() instanceof MethodInvocationTree call
                && call.getArguments().size() == 1
                && isQuery(trees.getElement(parent));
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
