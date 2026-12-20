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

import com.sun.source.tree.ClassTree;
import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.ImportTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.Tree;
import com.sun.source.util.TreeScanner;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * Finds the calls of {@code Templates.sql(String)} in a parsed compilation unit.
 *
 * <p>The search runs before the compiler resolves names, so a call is recognized by how the file refers to
 * {@code st.orm.template.Templates}:</p>
 * <ul>
 *   <li>{@code sql(...)}, in a file that imports the method statically and outside a class that declares a method of
 *       that name, which would take precedence over the import;</li>
 *   <li>{@code Templates.sql(...)}, in a file that imports the type or lives in its package;</li>
 *   <li>{@code st.orm.template.Templates.sql(...)}, anywhere.</li>
 * </ul>
 *
 * <p>Only calls with a single argument qualify. The search reads the tree through the compiler's exported API, so it
 * runs for every file without the plugin's {@code --add-exports} options.</p>
 *
 * <p>The expression of a hole is parsed after the file, so the same search runs on it once it exists: a template in a
 * hole is a template too.</p>
 *
 * @since 1.17
 */
final class TemplateCalls {

    private static final String PACKAGE = "st.orm.template";
    private static final String TYPE = "Templates";
    private static final String QUALIFIED_TYPE = PACKAGE + "." + TYPE;
    private static final String METHOD = "sql";

    /**
     * A {@code Templates.sql(String)} call.
     *
     * @param invocation the call.
     * @param shadowed whether a class around the call declares a method named {@code sql}, which takes precedence
     *                 over the static import for the call and for everything in its argument.
     */
    record Call(MethodInvocationTree invocation, boolean shadowed) {}

    private final boolean methodImported;
    private final boolean typeVisible;

    private TemplateCalls(boolean methodImported, boolean typeVisible) {
        this.methodImported = methodImported;
        this.typeVisible = typeVisible;
    }

    /**
     * Reads how the compilation unit refers to {@code Templates}.
     *
     * @param unit the parsed compilation unit.
     * @return the search for the unit.
     */
    static TemplateCalls of(CompilationUnitTree unit) {
        boolean methodImported = false;
        boolean typeImported = false;
        boolean packageImported = false;
        boolean otherTypeImported = false;
        for (ImportTree importTree : unit.getImports()) {
            String name = importTree.getQualifiedIdentifier().toString();
            if (importTree.isStatic()) {
                methodImported |= name.equals(QUALIFIED_TYPE + "." + METHOD) || name.equals(QUALIFIED_TYPE + ".*");
            } else if (name.equals(QUALIFIED_TYPE)) {
                typeImported = true;
            } else if (name.equals(PACKAGE + ".*")) {
                packageImported = true;
            } else if (name.endsWith("." + TYPE)) {
                otherTypeImported = true;
            }
        }
        ExpressionTree packageName = unit.getPackageName();
        boolean samePackage = packageName != null && packageName.toString().equals(PACKAGE);
        // A single-type import of another Templates takes precedence over the package and over an on-demand import.
        boolean typeVisible = typeImported || ((packageImported || samePackage) && !otherTypeImported);
        return new TemplateCalls(methodImported, typeVisible);
    }

    /**
     * Returns the {@code Templates.sql(String)} calls in a tree of the compilation unit.
     *
     * @param tree the compilation unit, or the expression of a hole.
     * @param shadowed whether a class around the tree declares a method named {@code sql}.
     * @return the calls, an enclosing call before the calls in its argument.
     */
    List<Call> find(Tree tree, boolean shadowed) {
        Scanner scanner = new Scanner(shadowed ? 1 : 0);
        scanner.scan(tree, null);
        return scanner.calls;
    }

    private final class Scanner extends TreeScanner<@Nullable Void, @Nullable Void> {
        private final List<Call> calls = new ArrayList<>();
        private int shadowingClasses;

        private Scanner(int shadowingClasses) {
            this.shadowingClasses = shadowingClasses;
        }

        @Override
        public @Nullable Void visitClass(ClassTree node, @Nullable Void unused) {
            boolean shadowing = node.getMembers().stream()
                    .anyMatch(member -> member instanceof MethodTree method && method.getName().contentEquals(METHOD));
            if (shadowing) {
                shadowingClasses++;
            }
            super.visitClass(node, unused);
            if (shadowing) {
                shadowingClasses--;
            }
            return null;
        }

        @Override
        public @Nullable Void visitMethodInvocation(MethodInvocationTree node, @Nullable Void unused) {
            if (node.getArguments().size() == 1 && isTemplateMethod(node.getMethodSelect())) {
                calls.add(new Call(node, shadowingClasses > 0));
            }
            return super.visitMethodInvocation(node, unused);
        }

        private boolean isTemplateMethod(ExpressionTree select) {
            if (select instanceof IdentifierTree identifier) {
                return methodImported && shadowingClasses == 0 && identifier.getName().contentEquals(METHOD);
            }
            // A method is selected by its simple name or as a member; there is no third form.
            MemberSelectTree member = (MemberSelectTree) select;
            if (!member.getIdentifier().contentEquals(METHOD)) {
                return false;
            }
            ExpressionTree qualifier = member.getExpression();
            if (qualifier instanceof IdentifierTree identifier) {
                return typeVisible && identifier.getName().contentEquals(TYPE);
            }
            return qualifier.toString().equals(QUALIFIED_TYPE);
        }
    }
}
