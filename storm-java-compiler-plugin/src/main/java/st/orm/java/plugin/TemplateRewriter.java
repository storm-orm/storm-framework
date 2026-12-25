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
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.util.JavacTask;
import com.sun.source.util.Trees;
import com.sun.tools.javac.api.BasicJavacTask;
import com.sun.tools.javac.parser.JavacParser;
import com.sun.tools.javac.parser.ParserFactory;
import com.sun.tools.javac.parser.Tokens.TokenKind;
import com.sun.tools.javac.tree.JCTree;
import com.sun.tools.javac.tree.JCTree.JCBinary;
import com.sun.tools.javac.tree.JCTree.JCCompilationUnit;
import com.sun.tools.javac.tree.JCTree.JCExpression;
import com.sun.tools.javac.tree.JCTree.JCLiteral;
import com.sun.tools.javac.tree.JCTree.JCMethodInvocation;
import com.sun.tools.javac.tree.JCTree.Tag;
import com.sun.tools.javac.tree.TreeMaker;
import com.sun.tools.javac.tree.TreeScanner;
import com.sun.tools.javac.util.Context;
import com.sun.tools.javac.util.JCDiagnostic;
import com.sun.tools.javac.util.List;
import com.sun.tools.javac.util.ListBuffer;
import com.sun.tools.javac.util.Log;
import com.sun.tools.javac.util.Log.DeferredDiagnosticHandler;
import com.sun.tools.javac.util.Names;
import com.sun.tools.javac.util.Position;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import javax.tools.Diagnostic;
import org.jspecify.annotations.Nullable;
import st.orm.java.plugin.TemplateCalls.Call;
import st.orm.java.plugin.TemplateText.Hole;
import st.orm.java.plugin.TemplateText.Holes;
import st.orm.plugin.SqlTextScanner;
import st.orm.plugin.TemplateStatement;

/**
 * Rewrites {@code sql(template)} into {@code sql(fragments, values)}.
 *
 * <p>The operands of the argument's {@code +} chain are the parts of the template. A string literal is SQL text; its
 * {@code ${expression}} holes are parsed by the compiler's own parser and become values. Every other operand is a
 * value as it stands. The call ends up with one array of fragments and one array of values, so that a fragment only
 * ever holds text that was written as a literal.</p>
 *
 * <p>This class is the only one of the plugin that reaches into the compiler's internal packages.</p>
 *
 * @since 1.17
 */
final class TemplateRewriter {

    private final Trees trees;
    private final JCCompilationUnit unit;
    private final TemplateCalls templateCalls;
    private final TreeMaker make;
    private final Names names;
    private final ParserFactory parsers;
    private final Log log;
    private final CharSequence source;
    private final Map<MethodInvocationTree, Template> templates = new HashMap<>();

    /**
     * The SQL text of a rewritten call.
     *
     * @param source the text of the source file.
     * @param fragments the texts that make up each fragment.
     */
    record Template(CharSequence source, java.util.List<java.util.List<Text>> fragments) {}

    /**
     * A text of a template and where it is written.
     *
     * @param sql the text.
     * @param start the offset in the source file at which it is written.
     * @param end the offset after it, or {@code start} when the text cannot be located inside its literal.
     */
    record Text(String sql, int start, int end) {}

    private TemplateRewriter(Context context, Trees trees, JCCompilationUnit unit, TemplateCalls templateCalls) {
        this.trees = trees;
        this.unit = unit;
        this.templateCalls = templateCalls;
        this.make = TreeMaker.instance(context).forToplevel(unit);
        this.names = Names.instance(context);
        this.parsers = ParserFactory.instance(context);
        this.log = Log.instance(context);
        try {
            this.source = unit.getSourceFile().getCharContent(true);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * Rewrites the given calls in place.
     *
     * @param task the compilation the calls belong to.
     * @param trees the compiler's tree utilities, for reporting errors.
     * @param unit the compilation unit that holds the calls.
     * @param templateCalls the search that found the calls, for the templates inside their holes.
     * @param calls the {@code sql(String)} calls to rewrite.
     * @return the SQL text of each rewritten call, those inside holes included.
     */
    static Map<MethodInvocationTree, Template> rewrite(
            JavacTask task,
            Trees trees,
            CompilationUnitTree unit,
            TemplateCalls templateCalls,
            Iterable<Call> calls
    ) {
        Context context = ((BasicJavacTask) task).getContext();
        TemplateRewriter rewriter = new TemplateRewriter(context, trees, (JCCompilationUnit) unit, templateCalls);
        calls.forEach(rewriter::rewrite);
        return rewriter.templates;
    }

    /**
     * Reports an error at an offset in a source file.
     *
     * @param task the compilation the file belongs to.
     * @param trees the compiler's tree utilities.
     * @param unit the compilation unit of the file.
     * @param position the offset.
     * @param message the error.
     */
    static void error(JavacTask task, Trees trees, CompilationUnitTree unit, int position, String message) {
        TreeMaker make = TreeMaker.instance(((BasicJavacTask) task).getContext());
        trees.printMessage(Diagnostic.Kind.ERROR, message, make.at(position).Erroneous(), unit);
    }

    private void rewrite(Call found) {
        JCMethodInvocation call = (JCMethodInvocation) found.invocation();
        ListBuffer<JCExpression> operands = new ListBuffer<>();
        flatten(call.args.head, operands);
        if (operands.stream().noneMatch(TemplateRewriter::isText)) {
            error(call.args.head, "sql(...) has no string literal. SQL text is written as string literals; "
                    + "everything else is bound as a value.");
            return;
        }
        Parts parts = new Parts();
        ArrayList<JCLiteral> literals = new ArrayList<>();
        boolean valid = true;
        for (JCExpression operand : operands) {
            if (isText(operand)) {
                literals.add((JCLiteral) operand);
            } else {
                valid &= appendText(found, literals, parts);
                literals.clear();
                valid &= checkOutsideLiteral(parts, operand);
                parts.addValue(operand);
            }
        }
        valid &= appendText(found, literals, parts);
        if (!valid) {
            // The errors are reported; the call stays as written so that the compiler reports nothing on top.
            return;
        }
        parts.closeFragment();
        make.at(call.pos);
        List<JCExpression> fragments = List.from(parts.fragments.stream().map(this::fragment).toList());
        call.args = List.of(array("String", fragments), array("Object", parts.values.toList()));
        templates.put(call, new Template(source, parts.fragments));
    }

    /** The parts of a template, in the order they are read. */
    private static final class Parts {
        private final java.util.List<java.util.List<Text>> fragments = new ArrayList<>();
        private final ListBuffer<JCExpression> values = new ListBuffer<>();
        private final SqlTextScanner scanner = new SqlTextScanner();
        private java.util.List<Text> fragment = new ArrayList<>();

        void addText(Text text) {
            fragment.add(text);
            scanner.append(text.sql());
        }

        /** Adds a value, which closes the fragment before it. */
        void addValue(JCExpression value) {
            closeFragment();
            values.add(value);
        }

        void closeFragment() {
            fragments.add(fragment);
            fragment = new ArrayList<>();
        }
    }

    /** Reports a value that follows an open quote, and returns whether it does not. */
    private boolean checkOutsideLiteral(Parts parts, JCTree value) {
        if (!parts.scanner.isInsideLiteral()) {
            return true;
        }
        error(value, TemplateStatement.VALUE_IN_LITERAL);
        return false;
    }

    /** Collects the operands of an unparenthesized {@code +} chain, left to right. */
    private static void flatten(JCExpression expression, ListBuffer<JCExpression> operands) {
        if (expression instanceof JCBinary binary && binary.hasTag(Tag.PLUS)) {
            flatten(binary.lhs, operands);
            flatten(binary.rhs, operands);
        } else {
            operands.add(expression);
        }
    }

    private static boolean isText(JCExpression operand) {
        return operand instanceof JCLiteral literal && literal.value instanceof String;
    }

    /**
     * Adds the text of adjacent literals to the template and turns its holes into values.
     *
     * <p>Adjacent literals are one stretch of text, so a hole reads the same whether or not the parser has already
     * joined the literals it is written across.</p>
     *
     * @return whether every hole of the text is a valid expression outside a string literal.
     */
    private boolean appendText(Call call, ArrayList<JCLiteral> literals, Parts parts) {
        if (literals.isEmpty()) {
            return true;
        }
        StringBuilder joined = new StringBuilder();
        literals.forEach(literal -> joined.append(literal.value));
        String template = joined.toString();
        Holes holes = TemplateText.scan(template);
        JCLiteral first = literals.get(0);
        Optional<SourceHoles> sourceHoles = literals.size() == 1 ? sourceHoles(first, holes) : Optional.empty();
        boolean valid = true;
        int position = 0;
        for (int index = 0; index < holes.holes().size(); index++) {
            Hole hole = holes.holes().get(index);
            String sql = holes.sql(template, position, hole.start());
            parts.addText(locate(first, sourceHoles, index, sql));
            position = hole.end();
            Location location = locate(first, sourceHoles, index, hole);
            valid &= checkOutsideLiteral(parts, make.at(location.start()).Erroneous());
            JCExpression value = parse(call, hole, location.start(), location.exact());
            if (value == null) {
                valid = false;
            } else {
                parts.addValue(value);
            }
        }
        if (holes.unterminated() >= 0) {
            int start = sourceHoles.map(found -> found.offset() + found.holes().unterminated()).orElse(first.pos);
            error(start, "Unterminated ${ in the SQL template. Write a literal ${ as \\\\${.");
            return false;
        }
        String sql = holes.sql(template, position, template.length());
        parts.addText(locate(first, sourceHoles, holes.holes().size(), sql));
        return valid;
    }

    /**
     * Where a hole is written in the source file.
     *
     * @param start the offset of the hole, or of its literal when the hole cannot be located.
     * @param exact whether the expression is written exactly as it appears in the literal's value.
     */
    private record Location(int start, boolean exact) {}

    private static Location locate(JCLiteral literal, Optional<SourceHoles> sourceHoles, int index, Hole hole) {
        if (sourceHoles.isEmpty()) {
            return new Location(literal.pos, false);
        }
        Hole written = sourceHoles.get().holes().holes().get(index);
        int start = sourceHoles.get().offset() + written.start();
        return new Location(start, written.expression().equals(hole.expression()));
    }

    /** Finds the text in front of the hole with the given index, or after the last hole. */
    private static Text locate(JCLiteral literal, Optional<SourceHoles> sourceHoles, int index, String sql) {
        if (sourceHoles.isEmpty()) {
            return new Text(sql, literal.pos, literal.pos);
        }
        SourceHoles written = sourceHoles.get();
        java.util.List<Hole> holes = written.holes().holes();
        int start = index == 0 ? 0 : holes.get(index - 1).end();
        int end = index == holes.size() ? written.length() : holes.get(index).start();
        return new Text(sql, written.offset() + start, written.offset() + end);
    }

    /**
     * The holes of a literal as they are written in the source file.
     *
     * @param offset the offset in the source file that the positions of the holes are relative to.
     * @param length the length of the literal without its quotes.
     * @param holes the holes found in the source text of the literal.
     */
    private record SourceHoles(int offset, int length, Holes holes) {}

    /**
     * Finds the holes of a literal in the source file, to report errors where the holes are written.
     *
     * <p>The value of a literal differs from its source text: escape sequences are replaced, a text block loses its
     * indentation and the parser joins literals that are concatenated. The holes still appear in the same order, so
     * the holes of the source text line up with the holes of the value whenever both scans find the same number of
     * them. When they do not, there is no reliable position inside the literal and errors are reported at the literal
     * itself.</p>
     */
    private Optional<SourceHoles> sourceHoles(JCLiteral literal, Holes holes) {
        int open = literal.pos;
        if (source.charAt(open) != '"') {
            return Optional.empty();
        }
        boolean textBlock = startsWithTextBlockDelimiter(open);
        int start = open + (textBlock ? 3 : 1);
        int end = start;
        while (end < source.length() && !closesLiteral(end, textBlock)) {
            end += source.charAt(end) == '\\' ? 2 : 1;
        }
        CharSequence written = source.subSequence(start, Math.min(end, source.length()));
        Holes found = TemplateText.scan(written);
        boolean aligned = found.holes().size() == holes.holes().size()
                && (found.unterminated() >= 0) == (holes.unterminated() >= 0);
        return aligned ? Optional.of(new SourceHoles(start, written.length(), found)) : Optional.empty();
    }

    private boolean closesLiteral(int offset, boolean textBlock) {
        return source.charAt(offset) == '"' && (!textBlock || startsWithTextBlockDelimiter(offset));
    }

    private boolean startsWithTextBlockDelimiter(int offset) {
        return offset + 2 < source.length() && source.charAt(offset + 1) == '"' && source.charAt(offset + 2) == '"';
    }

    /**
     * Parses the expression of a hole with the compiler's parser.
     *
     * @param call the call whose template holds the hole.
     * @param hole the hole.
     * @param start the offset of the hole in the source file.
     * @param exact whether the expression is written in the source file exactly as it appears in the literal's value.
     * @return the expression, or {@code null} when it is not a valid expression; the error is reported.
     */
    private @Nullable JCExpression parse(Call call, Hole hole, int start, boolean exact) {
        if (hole.expression().isBlank()) {
            error(start, "Empty ${} in the SQL template.");
            return null;
        }
        ArrayList<JCDiagnostic> diagnostics = new ArrayList<>();
        // The parser reports at offsets of the hole's own text. Those are kept from the build and replaced by one
        // error at the hole.
        DeferredDiagnosticHandler handler = new DeferredDiagnosticHandler(log) {
            @Override
            public void report(JCDiagnostic diagnostic) {
                diagnostics.add(diagnostic);
            }
        };
        JCExpression expression;
        boolean complete;
        try {
            JavacParser parser = parsers.newParser(hole.expression(), false, false, false);
            expression = parser.parseExpression();
            complete = parser.token().kind == TokenKind.EOF;
        } finally {
            log.popDiagnosticHandler(handler);
        }
        Optional<String> syntaxError = diagnostics.stream()
                .filter(diagnostic -> diagnostic.getKind() == Diagnostic.Kind.ERROR)
                .map(diagnostic -> diagnostic.getMessage(null))
                .findFirst();
        if (syntaxError.isPresent() || !complete) {
            error(start, "Invalid expression in ${" + hole.expression().strip() + "}"
                    + syntaxError.map(message -> ": " + message).orElse("") + ".");
            return null;
        }
        // A position inside the hole is only meaningful when the source text matches; otherwise the hole itself is
        // the most precise position there is.
        int expressionStart = start + 2;
        new TreeScanner() {
            @Override
            public void scan(JCTree tree) {
                if (tree != null && tree.pos != Position.NOPOS) {
                    tree.pos = exact ? expressionStart + tree.pos : start;
                }
                super.scan(tree);
            }
        }.scan(expression);
        // A template in a hole only exists as a tree from here on, so it is found and rewritten here.
        templateCalls.find(expression, call.shadowed()).forEach(this::rewrite);
        return expression;
    }

    /** Returns the texts of a fragment as one literal. */
    private JCExpression fragment(java.util.List<Text> texts) {
        return make.Literal(texts.stream().map(Text::sql).collect(Collectors.joining()));
    }

    /** Builds {@code new java.lang.<type>[] {elements}}; the qualified name holds whatever the file imports. */
    private JCExpression array(String type, List<JCExpression> elements) {
        JCExpression javaLang = make.Select(make.Ident(names.fromString("java")), names.fromString("lang"));
        return make.NewArray(make.Select(javaLang, names.fromString(type)), List.nil(), elements);
    }

    private void error(int position, String message) {
        error(make.at(position).Erroneous(), message);
    }

    private void error(JCTree tree, String message) {
        trees.printMessage(Diagnostic.Kind.ERROR, message, tree, unit);
    }
}
