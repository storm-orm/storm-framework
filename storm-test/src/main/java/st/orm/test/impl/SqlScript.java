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
package st.orm.test.impl;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * Runs the SQL scripts that set up a test database, for every test support of Storm alike.
 *
 * @since 1.18
 */
public final class SqlScript {

    private SqlScript() {
    }

    /**
     * Executes the statements of a script in their order.
     *
     * @param connection the connection to execute the statements on.
     * @param script the SQL script.
     * @throws SQLException if a statement fails.
     */
    public static void execute(Connection connection, String script) throws SQLException {
        for (String sql : statements(script)) {
            try (var statement = connection.createStatement()) {
                statement.execute(sql);
            }
        }
    }

    /**
     * Splits a SQL script into individual statements on semicolons, ignoring semicolons that appear inside line
     * comments, block comments, string literals, quoted identifiers and dollar-quoted strings. Fragments that contain
     * only comments and whitespace are dropped.
     */
    static List<String> statements(String script) {
        var statements = new ArrayList<String>();
        var current = new StringBuilder();
        boolean hasContent = false;
        int length = script.length();
        int i = 0;
        while (i < length) {
            char c = script.charAt(i);
            char next = i + 1 < length ? script.charAt(i + 1) : '\0';
            String delimiter = c == '$' ? dollarQuoteDelimiter(script, i) : null;
            if (c == '-' && next == '-') {
                int end = script.indexOf('\n', i);
                end = end == -1 ? length : end;
                current.append(script, i, end);
                i = end;
            } else if (c == '/' && next == '*') {
                int end = script.indexOf("*/", i + 2);
                end = end == -1 ? length : end + 2;
                current.append(script, i, end);
                i = end;
            } else if (c == '\'' || c == '"') {
                int end = i + 1;
                while (end < length) {
                    if (script.charAt(end) == c) {
                        if (c == '\'' && end + 1 < length && script.charAt(end + 1) == '\'') {
                            end += 2; // A doubled quote escapes itself within a string literal.
                            continue;
                        }
                        end++;
                        break;
                    }
                    end++;
                }
                current.append(script, i, end);
                hasContent = true;
                i = end;
            } else if (delimiter != null) {
                int end = script.indexOf(delimiter, i + delimiter.length());
                end = end == -1 ? length : end + delimiter.length();
                current.append(script, i, end);
                hasContent = true;
                i = end;
            } else if (c == ';') {
                if (hasContent) {
                    statements.add(current.toString().trim());
                }
                current.setLength(0);
                hasContent = false;
                i++;
            } else {
                current.append(c);
                hasContent |= !Character.isWhitespace(c);
                i++;
            }
        }
        if (hasContent) {
            statements.add(current.toString().trim());
        }
        return statements;
    }

    /**
     * Returns the delimiter of the dollar-quoted string that opens at the dollar sign, {@code $$} or {@code $tag$}, or
     * null when none opens there: the sign continues an identifier such as {@code a$b}, starts a positional parameter
     * such as {@code $1}, or stands alone.
     */
    private static @Nullable String dollarQuoteDelimiter(String script, int start) {
        if (start > 0 && (isDollarTagPart(script.charAt(start - 1)) || script.charAt(start - 1) == '$')) {
            return null;
        }
        int end = start + 1;
        while (end < script.length() && isDollarTagPart(script.charAt(end))) {
            end++;
        }
        if (end == script.length() || script.charAt(end) != '$' || Character.isDigit(script.charAt(start + 1))) {
            return null;
        }
        return script.substring(start, end + 1);
    }

    private static boolean isDollarTagPart(char c) {
        return Character.isLetterOrDigit(c) || c == '_';
    }
}
