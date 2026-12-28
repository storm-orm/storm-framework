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
import static org.junit.jupiter.api.Assertions.assertTrue;
import static st.orm.core.template.TemplateString.raw;

import java.util.List;
import org.junit.jupiter.api.Test;
import st.orm.Metamodel;
import st.orm.ResolveScope;
import st.orm.core.model.City;
import st.orm.core.template.Templates;

/**
 * Whether the text of a select names a column decides whether an index that holds the columns the select names
 * through the metamodel is known to serve it alone. A function name, a keyword, a type name, an alias, a literal or
 * a star inside a function names none; a bare word, a quoted identifier or a star outside a function may.
 */
public class SelectUsageTest {

    private static boolean namesNoColumn(String... fragments) {
        return SelectUsage.namesNoColumn(List.of(fragments));
    }

    @Test
    public void functionsKeywordsAliasesAndLiteralsNameNoColumn() {
        assertTrue(namesNoColumn("COUNT(*)"));
        assertTrue(namesNoColumn("MAX(", "), COUNT(*) AS total"));
        assertTrue(namesNoColumn("COALESCE(", ", 'none')"));
        assertTrue(namesNoColumn("CASE WHEN ", " > 1 THEN 'a' ELSE 'b' END"));
        assertTrue(namesNoColumn("CAST(", " AS VARCHAR(10)) AS \"Name\""));
        assertTrue(namesNoColumn("SUM(", ") OVER (PARTITION BY ", " ORDER BY ", " DESC)"));
        assertTrue(namesNoColumn("count ( * ), lower (", ")"));
        assertTrue(namesNoColumn("'it''s', 42, ", ""));
    }

    @Test
    public void aBareWordAQuotedIdentifierOrAStarOutsideAFunctionMayNameAColumn() {
        assertFalse(namesNoColumn("c.email"));
        assertFalse(namesNoColumn("MAX(", "), c.email"));
        assertFalse(namesNoColumn("\"email\""));
        assertFalse(namesNoColumn("`email`"));
        assertFalse(namesNoColumn("[email]"));
        assertFalse(namesNoColumn("*"));
        assertFalse(namesNoColumn("c.*"));
        assertFalse(namesNoColumn("(SELECT COUNT(*) FROM pet)"));
    }

    /** A compiled statement is kept with what its select list names, and so without the values of one query. */
    @Test
    public void aSelectListIsKeptWithoutItsValues() {
        var name = Metamodel.of(City.class, "name");
        var named = SelectUsage.NamedColumns.of(raw("CAST(\0 AS VARCHAR), \0", new byte[1024], name));
        assertEquals(new SelectUsage.NamedColumns(List.of("CAST(", " AS VARCHAR), ", ""), List.of(name), true), named);
        var columns = new Elements.Columns(List.of(name), ResolveScope.CASCADE, Elements.Clause.ORDER_BY_ASCENDING);
        assertEquals(new SelectUsage.NamedColumns(List.of("", ""), List.of(name), true), SelectUsage.NamedColumns.of(raw("\0", columns)));
        assertFalse(SelectUsage.NamedColumns.of(raw("\0", new City(1, "Utrecht"))).complete());
        assertFalse(SelectUsage.NamedColumns.of(raw("\0", Templates.select(City.class))).complete());
    }
}
