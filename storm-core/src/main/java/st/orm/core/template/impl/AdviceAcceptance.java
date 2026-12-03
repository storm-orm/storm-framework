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

import static java.util.Objects.requireNonNullElse;

import java.lang.StackWalker.StackFrame;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import st.orm.AcceptAdvice;

/**
 * Reads what the application accepts with {@link AcceptAdvice}: on the entity a statement reads or writes, and at
 * the call site a piece of advice is reported under.
 *
 * <p>What is accepted is a set of advice, held as the bits of a {@code long}, one per piece of {@link Advice}, so
 * what several frames accept is joined with {@code |} and one read of a call site answers for every piece of advice
 * at once.</p>
 *
 * <p>A frame accepts through its method and its class. A lambda counts as the method that declares it, through every
 * lambda or coroutine it is declared in, an anonymous class or a Kotlin interface's default implementations as the
 * class that declares them, and a repository proxy as the repository interface it implements.</p>
 *
 * <p>Nothing is decided here and nothing is remembered about a decision: a caller asks the entity, which costs no
 * walk, and the frames of the call site it reports under, which {@link CallSiteCapture} reads while they are on the
 * stack. What a class declares is read once per class.</p>
 *
 * @since 1.16
 */
final class AdviceAcceptance {

    private AdviceAcceptance() {
    }

    /** Every piece of advice, as an annotation without values accepts. */
    private static final long EVERYTHING = -1L;

    /** Packages whose classes never carry the annotation, skipped without reading them. */
    private static final List<String> SKIPPED = List.of("java.", "jdk.", "sun.", "kotlin.", "kotlinx.",
            "org.springframework.", "org.apache.", "org.junit.", "io.ktor.", "io.netty.", "org.eclipse.jetty.");

    /** Returns the advice an annotation accepts; none where there is no annotation. */
    private static long accepted(@Nullable AcceptAdvice annotation) {
        if (annotation == null) {
            return 0;
        }
        if (annotation.value().length == 0) {
            return EVERYTHING;
        }
        long accepted = 0;
        for (var anchor : annotation.value()) {
            for (var advice : Advice.values()) {
                // A value that names no advice is ignored.
                if (advice.anchor().equals(anchor)) {
                    accepted |= bit(advice);
                }
            }
        }
        return accepted;
    }

    private static long bit(Advice advice) {
        return 1L << advice.ordinal();
    }

    /** What a class accepts: on the class itself, and on its methods by name, the overloads of a name joined. */
    private record Declared(long type, Map<String, Long> methods) {}

    private static final ClassValue<Declared> DECLARED = new ClassValue<>() {
        @Override
        protected Declared computeValue(Class<?> type) {
            Map<String, Long> methods = new HashMap<>();
            try {
                for (Method method : type.getDeclaredMethods()) {
                    long accepted = accepted(method.getAnnotation(AcceptAdvice.class));
                    if (accepted != 0) {
                        methods.merge(method.getName(), accepted, (first, second) -> first | second);
                    }
                }
                return new Declared(accepted(type.getAnnotation(AcceptAdvice.class)), Map.copyOf(methods));
            } catch (LinkageError e) {
                // A class whose methods cannot be resolved accepts nothing.
                return new Declared(0, Map.of());
            }
        }
    };

    /**
     * Returns whether a set of accepted advice holds the advice.
     *
     * @param accepted the accepted advice, as {@link #accepted(Class)} and {@link #accepted(StackFrame)}
     *                 return it.
     * @param advice the advice.
     * @return {@code true} if the advice is accepted.
     */
    static boolean accepts(long accepted, Advice advice) {
        return (accepted & bit(advice)) != 0;
    }

    /**
     * Returns the advice a type accepts: an entity for the statements that read or write it, and for its own design
     * advice.
     *
     * @param type the type the advice is about.
     * @return the accepted advice.
     */
    static long accepted(Class<?> type) {
        return DECLARED.get(type).type();
    }

    /**
     * A class whose annotations count for the frames of a class, with the method such a frame stands for there, or
     * {@code null} where it stands for its own method.
     */
    private record Standing(Declared declared, @Nullable String method) {}

    /**
     * Where the frames of a class stand, read once per class: only the classes that carry an annotation, so the
     * frames of a class without one, which is nearly every frame, are passed without reading their method.
     */
    private static final ClassValue<List<Standing>> STANDINGS = new ClassValue<>() {
        @Override
        protected List<Standing> computeValue(Class<?> type) {
            var standings = new ArrayList<Standing>();
            collect(type, null, standings);
            return List.copyOf(standings);
        }
    };

    private static void collect(Class<?> type, @Nullable String method, List<Standing> standings) {
        if (Proxy.isProxyClass(type)) {
            for (var repository : type.getInterfaces()) {
                add(DECLARED.get(repository), method, standings);
            }
            return;
        }
        var name = type.getName();
        // A subclass generated at runtime, such as the proxy Spring puts around a transactional service, carries
        // none of the annotations of the class it extends; it counts as that class.
        if (name.contains("$$")) {
            collect(requireNonNullElse(type.getSuperclass(), Object.class), method, standings);
            return;
        }
        for (var skipped : SKIPPED) {
            if (name.startsWith(skipped)) {
                return;
            }
        }
        add(DECLARED.get(type), method, standings);
        // An anonymous or local class, such as a lambda or a coroutine, and a Kotlin interface's default
        // implementations, count as the method and class that declare them, through every lambda or coroutine a
        // lambda is declared in: none of the enclosing frames need be on the stack, as when a coroutine is launched.
        Class<?> enclosing = type.getEnclosingClass();
        if (enclosing == null || !(type.isAnonymousClass() || type.isLocalClass()
                || type.getSimpleName().equals("DefaultImpls"))) {
            return;
        }
        Method enclosingMethod = type.getEnclosingMethod();
        collect(enclosing, enclosingMethod != null ? enclosingMethod.getName() : method, standings);
    }

    private static void add(Declared declared, @Nullable String method, List<Standing> standings) {
        if (declared.type() != 0 || !declared.methods().isEmpty()) {
            standings.add(new Standing(declared, method));
        }
    }

    /**
     * Returns the advice a frame accepts: by its method and its class, or by the method and class it stands for.
     *
     * @param frame a frame of a walk that retains the class references.
     * @return the accepted advice.
     */
    static long accepted(StackFrame frame) {
        var standings = STANDINGS.get(frame.getDeclaringClass());
        long accepted = 0;
        // Nearly every frame: its class carries no annotation, so its method is not read.
        for (var standing : standings) {
            var declared = standing.declared();
            accepted |= declared.type();
            if (!declared.methods().isEmpty()) {
                String method = standing.method() != null ? standing.method() : frame.getMethodName();
                accepted |= declared.methods().getOrDefault(declaringMethod(method), 0L);
            }
        }
        return accepted;
    }

    /**
     * Returns the method a frame's method stands for: the method that declares a lambda, such as {@code orders} for
     * {@code lambda$orders$0} in Java or {@code orders$lambda$0} in Kotlin, and the method itself otherwise.
     */
    static String declaringMethod(String method) {
        if (method.startsWith("lambda$")) {
            int end = method.indexOf('$', 7);
            return end < 0 ? method : method.substring(7, end);
        }
        int end = method.indexOf('$');
        return end <= 0 ? method : method.substring(0, end);
    }
}
