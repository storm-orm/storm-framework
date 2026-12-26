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

import org.jspecify.annotations.Nullable;
import st.orm.Data;
import st.orm.DefaultJoinType;
import st.orm.Element;
import st.orm.JoinType;
import st.orm.core.template.impl.Elements.Source;
import st.orm.core.template.impl.Elements.Target;
import st.orm.core.template.impl.Elements.TemplateSource;
import st.orm.core.template.impl.Elements.TemplateTarget;

/**
 * A join element of a template.
 *
 * @param source the source of the join.
 * @param sourceAlias the alias of the join.
 * @param target the target of the join.
 * @param type the type of the join.
 * @param autoJoin whether the join must be automatically generated.
 * @param subtype the subtype of a single-table hierarchy whose rows the join matches among those of the shared table, or
 *                {@code null} for every row of the source.
 */
record Join(
        Source source,
        String sourceAlias,
        Target target,
        @Nullable String targetAlias,
        JoinType type,
        boolean autoJoin,
        @Nullable Class<? extends Data> subtype
) implements Element {
    Join {
        requireNonNull(source, "source");
        requireNonNull(sourceAlias, "alias");
        requireNonNull(target, "target");
        requireNonNull(type, "type");
        if (source instanceof TemplateSource && !(target instanceof TemplateTarget)) {
            throw new IllegalArgumentException("TemplateSource must be used in combination with TemplateTarget.");
        }
    }

    /**
     * A join the query names itself. A join onto a subtype matches the subtype's rows only.
     */
    Join (
            Source source,
            String sourceAlias,
            Target target,
            JoinType type
    ) {
        this(source, sourceAlias, target, null, type, false,
                source.type() != null && SubtypeDiscriminator.isSingleTableSubtype(source.type()) ? source.type() : null);
    }

    /**
     * A join derived from a foreign key. It matches on the primary key, which identifies the row across a hierarchy.
     */
    Join (
            Source source,
            String sourceAlias,
            Target target,
            @Nullable String targetAlias,
            JoinType type
    ) {
        this(source, sourceAlias, target, targetAlias, type, true, null);
    }

    /**
     * Returns the join a query reads the rows of a selected type from. The row must exist, so an outer join becomes an
     * inner join. A join of any other type keeps its type.
     *
     * @param subtype the selected type when it is a subtype of a single-table hierarchy, or {@code null}.
     */
    Join selecting(@Nullable Class<? extends Data> subtype) {
        return new Join(source, sourceAlias, target, targetAlias, type.isOuter() ? DefaultJoinType.INNER : type, autoJoin,
                subtype);
    }
}
