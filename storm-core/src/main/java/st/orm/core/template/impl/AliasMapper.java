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
import static java.util.Optional.empty;
import static st.orm.ResolveScope.CASCADE;
import static st.orm.ResolveScope.INNER;
import static st.orm.ResolveScope.OUTER;
import static st.orm.core.template.impl.RecordReflection.findSealedParent;
import static st.orm.core.template.impl.RecordReflection.getTableName;
import static st.orm.core.template.impl.RecordReflection.isExtensionField;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.SequencedCollection;
import java.util.Set;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import st.orm.Data;
import st.orm.Metamodel;
import st.orm.ResolveScope;
import st.orm.SqlTemplateException;
import st.orm.core.spi.ProjectionSource;
import st.orm.core.template.SqlDialect;
import st.orm.core.template.TableAliasResolver;
import st.orm.core.template.impl.QueryTables.MatchedRow;
import st.orm.mapping.SchemaResolver;
import st.orm.mapping.TableNameResolver;

final class AliasMapper {

    private final TableUse tableUse;
    private final QueryTables queryTables;
    private final Map<Class<? extends Data>, SequencedCollection<TableAlias>> aliasMap;
    private final Map<Class<? extends Data>, SequencedCollection<String>> joinAliases;
    private final List<Redirect> redirects;
    private final AliasMapper parent;
    private final TableAliasResolver tableAliasResolver;
    private final TableNameResolver tableNameResolver;
    private final SchemaResolver schemaResolver;
    private boolean recordsUse = true;
    private @Nullable JoinedTable conditionOf;

    /**
     * The place of an occurrence of a table in a query. The extension table of a subtype in a joined hierarchy has the
     * empty path, and the alias of the hierarchy's table as its origin.
     *
     * @param path the record field path that reaches the occurrence from the table it is derived from, or {@code null}
     *             for an occurrence addressed by its type.
     * @param origin the alias of the explicitly joined table the path starts from, or {@code null} for a path from the
     *               query's own table.
     * @param subtype the subtype the path starts at, when its extension table holds the first field: another subtype
     *                can have a field of the same name in its own table. {@code null} for any other path.
     */
    record Place(@Nullable String path, @Nullable String origin, @Nullable Class<? extends Data> subtype) {

        /** The place of an occurrence addressed by its type. */
        static final Place BY_TYPE = new Place(null, null, null);

        /** The place of the query's own table. */
        static final Place OWN_TABLE = new Place("", null, null);

        /** Returns the place at a path from the query's own table, or the one by type without a path. */
        static Place at(@Nullable String path) {
            return path == null ? BY_TYPE : new Place(path, null, null);
        }

        /** Returns this place for a path that starts at the subtype. */
        Place startingAt(Class<? extends Data> subtype) {
            return new Place(path, origin, subtype);
        }

        /** Returns whether a lookup of this place finds an occurrence at the other one. By type, it finds any. */
        boolean finds(Place other) {
            return path == null || path.equals(other.path) && Objects.equals(origin, other.origin)
                    && (subtype == null || other.subtype == null || subtype == other.subtype);
        }

        /** Returns the path as a query names it, which starts with the subtype if there is one. */
        @Nullable String qualifiedPath() {
            return subtype == null ? path : "%s.%s".formatted(subtype.getSimpleName(), path);
        }
    }

    /**
     * A registered occurrence of a table.
     */
    private record TableAlias(Class<? extends Data> table, Place place, String alias) {}

    /**
     * Alias entry with the place it was registered at and its nesting level: 0=current, 1=parent, etc.
     */
    private record AliasEntry(String alias, Place place, int level) {}

    /**
     * Where a path rooted at a table starts among the registrations: the path prefix that reaches the table from the
     * query's own table, or the origin of the occurrences derived from the explicit join of the table, with the nesting
     * level that holds the join. A path rooted at a subtype starts at the table of its hierarchy, and names the subtype.
     */
    private record Placement(String prefix, @Nullable String origin, @Nullable AliasMapper level,
                             @Nullable Class<? extends Data> subtype) {
        static final Placement ROOT = new Placement("", null, null, null);

        /** Returns the place at a path from the root. */
        Place resolve(String path) {
            return new Place(prefix.isEmpty() ? path : prefix + "." + path, origin, subtype);
        }
    }

    /**
     * A path from an explicitly joined table that reaches the row its join matched: the join equates the foreign key
     * the path starts with to the query's own table, or to a table that an earlier join names, so the path names the
     * occurrence of that table, and the paths beneath it name the occurrences that the paths of that table reach.
     *
     * @param origin the alias of the explicitly joined table.
     * @param prefix the name of the foreign key the join equates to the other table.
     * @param table the type by which the query holds the other table.
     * @param referenced the type the foreign key refers to, which is the type of the other table or another type that
     *                   maps the same table, and reads the same row.
     * @param paths the paths of the other table that lead to the same tables from the referenced type.
     * @param alias the alias of the other table.
     * @param target the origin of the occurrences that the paths of the other table reach: its alias, or {@code null} for
     *               the query's own table.
     * @param conditionOnly whether only the paths in the condition of the join name the other table, and the other ones
     *                      an occurrence of their own.
     */
    private record Redirect(String origin, String prefix, Class<? extends Data> table, Class<? extends Data> referenced,
                            Set<String> paths, String alias, @Nullable String target, boolean conditionOnly) {}

    /**
     * An explicitly joined table whose condition is being resolved.
     *
     * @param table the joined table.
     * @param alias the alias of the join.
     */
    private record JoinedTable(Class<? extends Data> table, String alias) {}

    /**
     * A resolution of aliases, which fails when the query does not hold a table or holds it more than once.
     *
     * @param <T> what the resolution returns.
     */
    @FunctionalInterface
    interface Resolution<T> {
        T resolve() throws SqlTemplateException;
    }

    /**
     * Creates the alias mapper of a statement.
     *
     * @param tableUse the tables the statement references.
     * @param queryTables the tables the statement holds, which decide the occurrence a type is read from.
     * @param tableAliasResolver the resolver of the aliases of derived occurrences.
     * @param tableNameResolver the resolver of table names.
     * @param schemaResolver the resolver of schemas.
     * @param parent the alias mapper of the enclosing statement, or {@code null}.
     */
    AliasMapper(TableUse tableUse,
                QueryTables queryTables,
                TableAliasResolver tableAliasResolver,
                TableNameResolver tableNameResolver,
                SchemaResolver schemaResolver,
                @Nullable AliasMapper parent) {
        this.tableUse = requireNonNull(tableUse);
        this.queryTables = requireNonNull(queryTables);
        this.tableAliasResolver = requireNonNull(tableAliasResolver);
        this.tableNameResolver = requireNonNull(tableNameResolver);
        this.schemaResolver = requireNonNull(schemaResolver);
        this.parent = parent;
        this.aliasMap = new HashMap<>();
        this.joinAliases = new HashMap<>();
        this.redirects = new ArrayList<>();
    }

    /**
     * Retrieves all aliases, including those from the parent. Note that the stream may contain duplicates as
     * parents may contain the same aliases.
     */
    private Stream<String> aliases() {
        // Effectively using CASCADE to include all aliases.
        var local = aliasMap.values().stream().flatMap(it -> it.stream()
                    .map(TableAlias::alias));
        var global = parent == null ? Stream.<String>of() : parent.aliases();
        return Stream.concat(local, global);
    }

    /**
     * Recursively collects all alias entries for a given table and place,
     * tagging each with its nesting depth (0 = current level, 1 = parent, etc.).
     *
     * <p>At each level it will:</p>
     * <ol>
     *   <li>Include any locally registered aliases the place finds</li>
     *   <li>Recurse into the parent mapper (incrementing {@code level} by 1)</li>
     * </ol></p>
     *
     * <p>The resulting stream emits <code>AliasEntry</code> instances with both the alias string and its {@code level},
     * so callers can apply their own filtering (e.g. only outer or only inner levels).</p>
     *
     * @param table the record type whose aliases are being collected.
     * @param place the place to look at.
     * @param level the current nesting depth: 0=current, 1=parent, etc.
     */
    private Stream<AliasEntry> collectAliasEntries(Class<? extends Data> table, Place place, int level) {
        var local = localAliasEntries(table, place, level);
        // Recurse to parent if present.
        var parentStream = parent == null
                ? Stream.<AliasEntry>empty()
                : parent.collectAliasEntries(table, place, level + 1);
        return Stream.concat(local, parentStream);
    }

    /**
     * Returns the entries of this level. A redirect says what the path names, also where the path has an occurrence of
     * its own. The condition of a join cannot name the tables that are derived from that join, as they are joined after
     * it.
     */
    private Stream<AliasEntry> localAliasEntries(Class<? extends Data> table, Place place, int level) {
        var redirected = redirectedAliasEntries(table, place, level).toList();
        return !redirected.isEmpty()
                ? redirected.stream()
                : aliasMap.getOrDefault(table, List.of()).stream()
                        .filter(ta -> place.finds(ta.place())
                                && (conditionOf == null || !conditionOf.alias().equals(ta.place().origin())))
                        .map(ta -> new AliasEntry(ta.alias(), ta.place(), level));
    }

    /**
     * Returns the entries a redirect at this level yields for the path from the explicitly joined table: the table of
     * the matched row for the foreign key the join equates, and the occurrences the paths of that table reach beneath
     * it. Those can be redirected in turn, where that table is joined by a key of its own.
     */
    private Stream<AliasEntry> redirectedAliasEntries(Class<? extends Data> table, Place place, int level) {
        var path = place.path();
        if (path == null || place.origin() == null) {
            return Stream.empty();
        }
        return redirects.stream()
                .filter(redirect -> redirect.origin().equals(place.origin()))
                .filter(redirect -> !redirect.conditionOnly()
                        || (conditionOf != null && conditionOf.alias().equals(redirect.origin())))
                .flatMap(redirect -> {
                    if (path.equals(redirect.prefix())) {
                        return redirect.table() == table || redirect.referenced() == table
                                ? Stream.of(new AliasEntry(redirect.alias(), place, level))
                                : Stream.empty();
                    }
                    if (!path.startsWith(redirect.prefix() + ".")) {
                        return Stream.empty();
                    }
                    var rest = path.substring(redirect.prefix().length() + 1);
                    if (!redirect.paths().contains(rest)) {
                        return Stream.empty();
                    }
                    return localAliasEntries(table, new Place(rest, redirect.target(), null), level)
                            .map(entry -> new AliasEntry(entry.alias(), place, level));
                });
    }

    /**
     * Returns the exception for a lookup that finds more than one occurrence, which names the paths to choose from.
     */
    private static SqlTemplateException multipleFoundException(Class<? extends Data> table,
                                                               @Nullable String path,
                                                               List<AliasEntry> entries) {
        if (path != null && entries.stream().allMatch(entry -> entry.place().subtype() == null)) {
            return new SqlTemplateException("Multiple aliases found for: %s at path: '%s'. Use INNER scope to limit alias resolution to the current scope.".formatted(table.getSimpleName(), path));
        }
        return multiplePathsFoundException(table, entries.stream().map(entry -> entry.place().qualifiedPath()).toList());
    }

    public String useAlias(Class<? extends Data> table,
                           String alias) throws SqlTemplateException {
        if (collectAliasEntries(table, Place.BY_TYPE, 0)
                .filter(e -> e.alias().equals(alias))
                .findAny()
                .isEmpty()) {
            throw new SqlTemplateException("Alias %s for table %s not found.".formatted(alias, table.getSimpleName()));
        }
        return alias;
    }

    /**
     * Returns whether an occurrence of the table is registered at the current nesting level.
     */
    boolean isRegistered(Class<? extends Data> table) {
        return aliasMap.containsKey(table);
    }

    private boolean exists(Class<? extends Data> table, ResolveScope scope) throws SqlTemplateException {
        return findAlias(table, null, scope).isPresent();
    }

    /**
     * Returns the primary alias for the specified table.
     *
     * @param table the table to get the alias for.
     * @return the primary alias.
     */
    public Optional<String> getPrimaryAlias(Class<? extends Data> table) throws SqlTemplateException {
        return findAlias(table, null, INNER);
    }

    /**
     * Returns the alias for the table at the specified path.
     *
     * <p><strong>Note:</strong> The alias returned is safe for use in SQL and does not require escaping.</p>
     *
     * @param metamodel the metamodel of the table to get the alias for.
     * @param scope the scope to resolve the alias in.
     * @param dialect the SQL dialect to use in case the alias is based on table name and potentially requires escaping.
     * @return the alias for the table at the specified path.
     * @throws SqlTemplateException if the alias could not be resolved.
     */
    public String getAlias(Metamodel<?, ?> metamodel,
                           ResolveScope scope,
                           SqlDialect dialect) throws SqlTemplateException {
        return getAlias(metamodel, scope, dialect, () -> notFoundException(metamodel,
                "Alias for table not found at %s: %s is not part of this query. Join the table or reference it through a path from the query root.".formatted(
                        metamodel, metamodel.tableType().getSimpleName())));
    }

    /**
     * Returns the alias for the table at the specified path.
     *
     * <p><strong>Note:</strong> The alias returned is safe for use in SQL and does not require escaping.</p>
     *
     * @param metamodel the metamodel of the table to get the alias for.
     * @param scope the scope to resolve the alias in.
     * @param dialect the SQL dialect to use in case the alias is based on table name and potentially requires escaping.
     * @param exceptionSupplier the exception supplier to use in case the alias could not be resolved.
     * @return the alias for the table at the specified path.
     * @throws SqlTemplateException if the alias could not be resolved.
     */
    public String getAlias(Metamodel<?, ?> metamodel,
                           ResolveScope scope,
                           SqlDialect dialect,
                           Supplier<SqlTemplateException> exceptionSupplier) throws SqlTemplateException {
        var table = metamodel.table();
        String path = table.fieldPath();
        if (!Data.class.isAssignableFrom(table.fieldType())) {
            throw new SqlTemplateException("Component type of table %s not a Data type: %s.".formatted(table, table.fieldType().getSimpleName()));
        }
        if (path.isEmpty()) {
            // A subtype names the table registered under it, a join of its own or its extension table in a joined
            // hierarchy, and the table of its hierarchy otherwise. A field of it names the table that holds the field.
            var level = levelOf(metamodel.root(), scope);
            var hierarchy = level == null ? null : level.hierarchyOf(metamodel.root());
            if (hierarchy != null && (!metamodel.fieldPath().isEmpty() || !level.isRegistered(metamodel.root()))) {
                return findAlias(metamodel, scope).orElseThrow(exceptionSupplier);
            }
            if (level != null && level.queryTables.isRootSource(metamodel.root())) {
                return level.ownAlias();
            }
            var placement = level == null || hierarchy != null ? Placement.ROOT : placement(metamodel.root(), scope);
            if (placement.origin() != null) {
                // A type the query reads from the join that names it is that join, whichever occurrences a path registers.
                return use(table.fieldType(), placement.origin(), requireNonNull(placement.level()));
            }
            return getAlias(table.fieldType(), Place.BY_TYPE, scope, dialect, exceptionSupplier);
        }
        var placement = placementBeyond(metamodel.root(), scope);
        if (placement == null) {
            throw exceptionSupplier.get();
        }
        return getAlias(table.fieldType(), placement.resolve(path), scope, dialect, exceptionSupplier);
    }

    /**
     * Returns where a path rooted at {@code root} starts: at the query's own table, at the path the root is reached by
     * from it, or at the join that names the root, whose alias is then the origin of the occurrences the path reaches.
     * The nearest level the scope admits that registers the root decides, and the tables of that level say which of the
     * three it is, as {@link QueryTables#selectedPathsTo(Class)} states; a root no level registers starts at the
     * query's own table, and so does a root the query reads at more than one path: both are for resolution by type to
     * report. A path rooted at a subtype starts at the hierarchy whose table holds its rows, unless the query reads the
     * subtype by itself. In the condition of a join, a path rooted at the joined table starts at that join, as
     * {@link #inConditionOf(Class, String, Supplier)} states.
     *
     * @param root the table the path is rooted at.
     * @param scope the scope the path resolves in.
     * @throws SqlTemplateException if the root is joined explicitly more than once, so the path cannot tell the joins
     *                              apart.
     */
    private Placement placement(Class<? extends Data> root, ResolveScope scope) throws SqlTemplateException {
        var mapper = levelOf(root, scope);
        if (mapper == null) {
            return Placement.ROOT;
        }
        var hierarchy = mapper.hierarchyOf(root);
        var table = hierarchy == null ? root : hierarchy;
        var subtype = hierarchy == null ? null : root;
        if (mapper.isOwnTable(table)) {
            return subtype == null ? Placement.ROOT : new Placement("", null, null, subtype);
        }
        if (mapper.isConditionOf(table)) {
            return new Placement("", requireNonNull(mapper.conditionOf).alias(), mapper, subtype);
        }
        var paths = mapper.queryTables.selectedPathsTo(table);
        if (paths.size() == 1) {
            return new Placement(paths.iterator().next(), null, null, subtype);
        }
        if (!paths.isEmpty()) {
            return Placement.ROOT;
        }
        var joined = mapper.joinAliases.getOrDefault(table, List.of());
        if (joined.size() > 1) {
            throw new SqlTemplateException("Multiple joins found for %s: %s. Reference the table through a path from the query root or join it once.".formatted(table.getSimpleName(), String.join(", ", joined)));
        }
        return new Placement("", joined.isEmpty() ? null : joined.getFirst(), mapper, subtype);
    }

    /**
     * Returns where a path that leads beyond its root starts, as {@link #placement(Class, ResolveScope)} states, or
     * {@code null} if the query does not hold the root. The query's own table can have a field of the same name, which
     * the path does not mean.
     *
     * @throws SqlTemplateException if the query holds the root more than once, so the path cannot tell which one it is.
     */
    private @Nullable Placement placementBeyond(Class<? extends Data> root, ResolveScope scope) throws SqlTemplateException {
        var level = levelOf(root, scope);
        if (level == null) {
            return null;
        }
        var hierarchy = level.hierarchyOf(root);
        var table = hierarchy == null ? root : hierarchy;
        var paths = level.queryTables.selectedPathsTo(table);
        if (paths.size() < 2 || level.isOwnTable(table) || level.isConditionOf(table)) {
            return placement(root, scope);
        }
        var occurrences = level.collectAliasEntries(table, Place.BY_TYPE, 0)
                .filter(entry -> entry.level() == 0 && entry.place().origin() == null)
                .toList();
        var occurrence = level.findOccurrenceWithoutRepeatedTable(occurrences, 0);
        if (occurrence == null) {
            throw multiplePathsFoundException(table, paths.stream().sorted().toList());
        }
        return new Placement(requireNonNull(occurrence.place().path()), null, null, hierarchy == null ? null : root);
    }

    /**
     * Returns the nearest level the scope admits that registers a type, a projection of it as the query's own table, or
     * the hierarchy it is a subtype of, or {@code null} when no level does.
     */
    @Nullable AliasMapper levelOf(Class<? extends Data> type, ResolveScope scope) throws SqlTemplateException {
        for (var mapper = scope == OUTER ? parent : this; mapper != null; mapper = mapper.parent) {
            if (mapper.isRegistered(type) || mapper.queryTables.isRootSource(type) || mapper.hierarchyOf(type) != null) {
                return mapper;
            }
            if (scope == INNER) {
                break;
            }
        }
        return null;
    }

    /**
     * Returns the sealed entity whose table holds the rows of a subtype at this nesting level, or {@code null} for a
     * type that is no subtype, whose hierarchy the level does not register, or that the query reads by itself. The
     * query's own table comes first, and {@link QueryTables#hierarchyOf(Class)} decides between a hierarchy the query
     * joins and the subtype itself, as it does for the rows a query selects.
     */
    private @Nullable Class<? extends Data> hierarchyOf(Class<? extends Data> type) throws SqlTemplateException {
        var hierarchy = findSealedParent(type).filter(this::isRegistered).orElse(null);
        if (hierarchy == null || isOwnTable(hierarchy)) {
            return hierarchy;
        }
        return queryTables.hierarchyOf(type);
    }

    /**
     * Returns whether the type is the query's own table at this nesting level.
     */
    private boolean isOwnTable(Class<? extends Data> type) {
        return aliasMap.getOrDefault(type, List.of()).stream().anyMatch(entry -> entry.place().equals(Place.OWN_TABLE));
    }

    /**
     * Returns whether the type is the table of the join whose condition is being resolved at this nesting level.
     */
    private boolean isConditionOf(Class<? extends Data> type) {
        return conditionOf != null && conditionOf.table() == type;
    }

    /**
     * Returns the exception for a column whose table the query does not hold. In the condition of a join, a path from
     * the joined table can lead to a table that the query joins after it, which the condition cannot read.
     *
     * @param metamodel the column, by a path from the table that it starts at.
     * @param message the message for a column outside the condition of a join of that table.
     */
    SqlTemplateException notFoundException(Metamodel<?, ?> metamodel, String message) {
        for (var mapper = this; mapper != null; mapper = mapper.parent) {
            var joined = mapper.conditionOf == null ? null : mapper.conditionOf.table();
            if (joined != null && (joined == metamodel.root() || joined == findSealedParent(metamodel.root()).orElse(null))) {
                return new SqlTemplateException("The condition of the join of %1$s names a column of %2$s at '%3$s', a table beyond the rows the join adds, which the condition cannot read. Compare the columns of %1$s itself, or name the table by a path from %4$s."
                        .formatted(joined.getSimpleName(), metamodel.tableType().getSimpleName(),
                                metamodel.path().isEmpty() ? metamodel.fieldPath() : metamodel.path(),
                                requireNonNull(mapper.queryTables.joinedOn(joined)).getSimpleName()));
            }
        }
        return new SqlTemplateException(message);
    }

    /**
     * Resolves the condition of an explicit join. The condition says which rows the join adds, so a path rooted at the
     * joined table names those rows, also where the query holds the table at another place: at a foreign key of its own
     * table, which a path rooted at that table names. The query's own table keeps its place, as a path cannot tell it
     * from a join of the same table.
     *
     * @param table the joined table.
     * @param alias the alias of the join.
     * @param condition compiles the condition.
     * @return what the condition compiles to.
     * @param <T> what the condition compiles to.
     */
    <T> T inConditionOf(Class<? extends Data> table, String alias, Supplier<T> condition) {
        conditionOf = new JoinedTable(table, alias);
        try {
            return condition.get();
        } finally {
            conditionOf = null;
        }
    }

    /**
     * Returns the alias of the table at the path of a metamodel rooted at {@code root}, resolved at the current
     * nesting level: a path from the query's own table, from the path the root is reached by from it, or from the
     * explicit join of the root. An empty path names the root itself: the occurrence at the path the root is reached
     * by, or the root's only occurrence.
     *
     * @param root the table the path is rooted at.
     * @param table the table at the end of the path.
     * @param path the path from the root to the table.
     * @return the alias, or empty when the table is not registered at the path.
     * @throws SqlTemplateException if the alias is ambiguous.
     */
    public Optional<String> findAlias(Class<? extends Data> root,
                                      Class<? extends Data> table,
                                      String path) throws SqlTemplateException {
        return findAlias(root, table, path, INNER);
    }

    /**
     * Returns the alias of the table at the path of a metamodel rooted at {@code root}, resolved in the given scope:
     * at the current nesting level, in the enclosing levels only, or in the nearest level that registers the root.
     * The path is placed as {@link #findAlias(Class, Class, String)} places it, at the level the scope selects.
     *
     * @param root the table the path is rooted at.
     * @param table the table at the end of the path.
     * @param path the path from the root to the table.
     * @param scope the scope to resolve the alias in.
     * @return the alias, or empty when the table is not registered at the path in the scope.
     * @throws SqlTemplateException if the alias is ambiguous.
     */
    public Optional<String> findAlias(Class<? extends Data> root,
                                      Class<? extends Data> table,
                                      String path,
                                      ResolveScope scope) throws SqlTemplateException {
        var mapper = path.isEmpty() ? levelOf(root, scope) : null;
        var hierarchy = mapper == null ? null : mapper.hierarchyOf(root);
        if (hierarchy != null) {
            // The query's own table is named before a join of the same table.
            return mapper.findAliasAt(hierarchy, mapper.isOwnTable(hierarchy) ? Place.OWN_TABLE : Place.BY_TYPE, INNER);
        }
        if (mapper != null && mapper.queryTables.isRootSource(root)) {
            return Optional.of(mapper.ownAlias());
        }
        if (path.isEmpty()) {
            var placement = placement(root, scope);
            if (placement.origin() != null) {
                return Optional.of(use(table, placement.origin(), requireNonNull(placement.level())));
            }
            return findAliasAt(table, placement.prefix().isEmpty() ? Place.BY_TYPE : Place.at(placement.prefix()), scope);
        }
        var placement = placementBeyond(root, scope);
        return placement == null
                ? empty()
                : findAliasAt(table, placement.resolve(path), scope);
    }

    /**
     * Returns the alias of the table at a path of the query's own table. A path of a sealed entity starts at a field of
     * a subtype, whose extension table can hold it.
     *
     * @param root the query's own type, or the subtype declaring the field the path starts with.
     * @param table the table at the end of the path.
     * @param path the path from the query's own table to the table.
     * @return the alias, or empty when the table is not registered at the path.
     * @throws SqlTemplateException if the alias is ambiguous.
     */
    public Optional<String> findOwnAlias(Class<? extends Data> root,
                                         Class<? extends Data> table,
                                         String path) throws SqlTemplateException {
        return findAliasAt(table, Place.at(path).startingAt(root), INNER);
    }

    /**
     * Returns the alias of the table at a path of a sealed entity the query holds, which starts at a field of a subtype.
     *
     * @param hierarchy the sealed entity.
     * @param subtype the subtype declaring the field the path starts with.
     * @param table the table at the end of the path.
     * @param path the path from the sealed entity to the table.
     * @return the alias, or empty when the table is not registered at the path.
     * @throws SqlTemplateException if the alias is ambiguous.
     */
    public Optional<String> findSubtypeAlias(Class<? extends Data> hierarchy,
                                             Class<? extends Data> subtype,
                                             Class<? extends Data> table,
                                             String path) throws SqlTemplateException {
        var placement = requireNonNull(placementBeyond(hierarchy, INNER));
        return findAliasAt(table, placement.resolve(path).startingAt(subtype), INNER);
    }

    /**
     * Returns the alias of the table that holds the column of a metamodel, resolved in the given scope. A field of a
     * subtype is a column of its hierarchy's table, or of its extension table in a joined hierarchy when other subtypes
     * do not declare it.
     *
     * @param metamodel the metamodel of the column.
     * @param scope the scope to resolve the alias in.
     * @return the alias, or empty when the table is not registered at the metamodel's path in the scope.
     * @throws SqlTemplateException if the alias is ambiguous.
     */
    public Optional<String> findAlias(Metamodel<?, ?> metamodel, ResolveScope scope) throws SqlTemplateException {
        return findAlias(metamodel.root(), metamodel.tableType(), metamodel.path(), metamodel.fieldPath(), scope);
    }

    /**
     * Returns the alias of the table that holds a field, as {@link #findAlias(Metamodel, ResolveScope)} states.
     *
     * @param root the type the path is rooted at.
     * @param table the table at the end of the path.
     * @param path the path from the root to the table.
     * @param fieldPath the path from the root to the field.
     * @param scope the scope to resolve the alias in.
     */
    public Optional<String> findAlias(Class<? extends Data> root,
                                      Class<? extends Data> table,
                                      String path,
                                      String fieldPath,
                                      ResolveScope scope) throws SqlTemplateException {
        var alias = findAlias(root, table, path, scope);
        var level = path.isEmpty() ? levelOf(root, scope) : null;
        var hierarchy = level == null ? null : level.hierarchyOf(root);
        return alias.isPresent() && hierarchy != null && isExtensionField(hierarchy, fieldPath)
                ? findExtensionAlias(root, alias.get(), scope)
                : alias;
    }

    /**
     * Generates and registers the alias of the extension table of a subtype in a joined hierarchy, whose join is
     * rendered when the query reads a column of it.
     *
     * @param subtype the subtype.
     * @param hierarchy the joined hierarchy.
     * @param hierarchyAlias the alias of the hierarchy's own table.
     * @param dialect the SQL dialect, which makes the alias safe to render.
     * @return the generated alias.
     * @throws SqlTemplateException if no alias could be generated.
     */
    public String generateExtensionAlias(Class<? extends Data> subtype,
                                         Class<? extends Data> hierarchy,
                                         String hierarchyAlias,
                                         SqlDialect dialect) throws SqlTemplateException {
        return generateAlias(subtype, new Place("", hierarchyAlias, null), hierarchy, hierarchyAlias, dialect);
    }

    /**
     * Returns the alias of the extension table of a subtype in a joined hierarchy.
     *
     * @param subtype the subtype.
     * @param hierarchyAlias the alias of the hierarchy's own table.
     * @param scope the scope to resolve the alias in.
     * @return the alias, or empty when the query does not read the extension tables of the hierarchy.
     */
    public Optional<String> findExtensionAlias(Class<? extends Data> subtype,
                                               String hierarchyAlias,
                                               ResolveScope scope) throws SqlTemplateException {
        return findAliasAt(subtype, new Place("", hierarchyAlias, null), scope);
    }

    /**
     * Returns the alias for the table at the specified path.
     *
     * <p><strong>Note:</strong> The alias returned is safe for use in SQL and does not require escaping.</p>
     *
     * @param table the table to get the alias for.
     * @param path the path of the table (optional).
     * @param scope the scope to resolve the alias in.
     * @param dialect the SQL dialect to use in case the alias is based on table name and potentially requires escaping.
     * @param exceptionSupplier the exception supplier to use in case the alias could not be resolved.
     * @return the alias for the table at the specified path.
     * @throws SqlTemplateException if the alias could not be resolved.
     */
    public String getAlias(Class<? extends Data> table,
                           @Nullable String path,
                           ResolveScope scope,
                           SqlDialect dialect,
                           Supplier<SqlTemplateException> exceptionSupplier) throws SqlTemplateException {
        return getAlias(table, Place.at(path), scope, dialect, exceptionSupplier);
    }

    /**
     * Returns the alias for the table at the specified place.
     *
     * <p><strong>Note:</strong> The alias returned is safe for use in SQL and does not require escaping.</p>
     *
     * @param table the table to get the alias for.
     * @param place the place of the table.
     * @param scope the scope to resolve the alias in.
     * @param dialect the SQL dialect to use in case the alias is based on table name and potentially requires escaping.
     * @param exceptionSupplier the exception supplier to use in case the alias could not be resolved.
     * @return the alias for the table at the specified place.
     * @throws SqlTemplateException if the alias could not be resolved.
     */
    private String getAlias(Class<? extends Data> table,
                            Place place,
                            ResolveScope scope,
                            SqlDialect dialect,
                            Supplier<SqlTemplateException> exceptionSupplier) throws SqlTemplateException {
        var alias = findAliasAt(table, place, scope).orElse("");
        if (!alias.isEmpty()) {
            return alias;
        }
        if (place.path() != null) {
            throw exceptionSupplier.get();
        }
        if (exists(table, scope)) {
            // Table is registered, but alias could not be resolved (due to empty registration). Revert to full table name.
            return getTableName(table, tableNameResolver, schemaResolver).qualified(dialect);
        }
        throw exceptionSupplier.get();
    }

    /** Returns the alias of the query's own table at this nesting level. */
    private String ownAlias() {
        return aliasMap.values().stream()
                .flatMap(SequencedCollection::stream)
                .filter(occurrence -> occurrence.place().equals(Place.OWN_TABLE))
                .map(TableAlias::alias)
                .findFirst()
                .orElseThrow();
    }

    /**
     * Returns the alias of the table at a path of a projection that is read from the rows of its source. The path leads
     * to the same table in the source, which can hold it as another type: the entity itself, or a projection of it.
     *
     * @param source the source of the projection the path is rooted at.
     * @param table the type of the table in the projection.
     * @param path the path from the projection to the table.
     * @return the alias, or empty when the table is not registered at the path.
     * @throws SqlTemplateException if the alias is ambiguous.
     */
    public Optional<String> findSourceAlias(Class<? extends Data> source,
                                            Class<? extends Data> table,
                                            String path) throws SqlTemplateException {
        if (path.isEmpty()) {
            return findAlias(source, source, path);
        }
        // A path that reads the row a join matched leads to the type that the key of the joined table refers to, which
        // the query can hold as another type.
        var types = new LinkedHashSet<>(aliasMap.keySet());
        redirects.forEach(redirect -> types.add(redirect.referenced()));
        for (var held : types) {
            if (ProjectionSource.sourceOf(held) == ProjectionSource.sourceOf(table)) {
                var alias = findAlias(source, held, path);
                if (alias.isPresent()) {
                    return alias;
                }
            }
        }
        return empty();
    }

    /**
     * Returns the only occurrence at {@code level} that was reached without passing the same table twice, or
     * {@code null} when that does not single one out.
     *
     * <p>Going around a cycle registers an occurrence whose path revisits a table it already passed through, and such
     * a repetition is never what a caller naming the table by type meant: it is only reachable by continuing past the
     * occurrence that was navigated to. Occurrences reached along genuinely separate branches revisit nothing, so they
     * all survive here and remain ambiguous, as do two occurrences registered under the same path.</p>
     *
     * @param entries the alias entries to consider.
     * @param level the nesting level to resolve within.
     * @return the single occurrence reached without repeating a table, or {@code null} when there is not exactly one.
     */
    @Nullable
    private AliasEntry findOccurrenceWithoutRepeatedTable(List<AliasEntry> entries, int level) {
        var pathToTable = mapperAtLevel(level).registeredTablesByPath();
        AliasEntry found = null;
        for (var candidate : entries) {
            if (candidate.level() != level || revisitsTable(candidate.place().path(), pathToTable)) {
                continue;
            }
            if (found != null) {
                // More than one occurrence was reached without going around a cycle.
                return null;
            }
            found = candidate;
        }
        return found;
    }

    /**
     * Returns whether the given path passes the same table more than once, which is what a trip around a cycle in the
     * table graph produces. A path that is absent or empty passes nothing and never repeats.
     */
    private static boolean revisitsTable(@Nullable String path,
                                         Map<String, Class<? extends Data>> pathToTable) {
        if (path == null || path.isEmpty()) {
            return false;
        }
        var visited = new HashSet<Class<? extends Data>>();
        // Every path starts at the root, which is registered under the empty path, so a path that arrives back at the
        // root table has gone around a cycle just as one that returns to a table it joined along the way.
        var rootTable = pathToTable.get("");
        if (rootTable != null) {
            visited.add(rootTable);
        }
        var prefix = new StringBuilder();
        for (var component : path.split("\\.")) {
            if (!prefix.isEmpty()) {
                prefix.append('.');
            }
            prefix.append(component);
            // Components that do not name a table of their own, such as inline records, register no alias and simply
            // extend the path towards the table that follows them.
            var table = pathToTable.get(prefix.toString());
            if (table != null && !visited.add(table)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Returns the table registered at each path at this level. A path carrying more than one table cannot place that
     * path in the graph and is left out, which only makes {@link #revisitsTable} less willing to report a repeat.
     */
    private Map<String, Class<? extends Data>> registeredTablesByPath() {
        var tablesByPath = new HashMap<String, Class<? extends Data>>();
        var ambiguousPaths = new HashSet<String>();
        for (var entry : aliasMap.entrySet()) {
            for (var tableAlias : entry.getValue()) {
                var registeredPath = tableAlias.place().path();
                if (registeredPath == null || tableAlias.place().origin() != null) {
                    continue;
                }
                var existing = tablesByPath.putIfAbsent(registeredPath, entry.getKey());
                if (existing != null && !existing.equals(entry.getKey())) {
                    ambiguousPaths.add(registeredPath);
                }
            }
        }
        tablesByPath.keySet().removeAll(ambiguousPaths);
        return tablesByPath;
    }

    /** Returns the mapper {@code level} steps up the parent chain, or the outermost one when the chain is shorter. */
    private AliasMapper mapperAtLevel(int level) {
        var mapper = this;
        for (int step = 0; step < level && mapper.parent != null; step++) {
            mapper = mapper.parent;
        }
        return mapper;
    }

    public Optional<String> findAlias(Class<? extends Data> table,
                                      @Nullable String path,
                                      ResolveScope scope) throws SqlTemplateException {
        return findAliasAt(table, Place.at(path), scope);
    }

    /**
     * Returns the alias of the table at a place. The table the alias belongs to is marked as referenced at the level it
     * was found, so an enclosing query renders the join a correlated subquery names through it.
     *
     * @param table the table to get the alias for.
     * @param place the place of the table.
     * @param scope the scope to resolve the alias in.
     * @return the alias, or empty when the table is not registered at the place.
     * @throws SqlTemplateException if the alias is ambiguous.
     */
    private Optional<String> findAliasAt(Class<? extends Data> table,
                                         Place place,
                                         ResolveScope scope) throws SqlTemplateException {
        var entries = collectAliasEntries(table, place, 0).toList();
        var filtered = entries.stream()
                .filter(e -> switch (scope) {
                    case INNER   -> e.level() == 0;
                    case OUTER   -> e.level() >  0;
                    case CASCADE -> true;
                })
                .toList();
        if (filtered.isEmpty()) {
            return empty();
        }
        var entry = filtered.getFirst();
        if (filtered.size() > 1) {
            if (filtered.get(1).level() == entry.level()) {
                // An occurrence a path from an explicitly joined table reaches is named by that path alone: a table
                // named by type is the query's own, one of its graph, or one joined explicitly, when there is one.
                var level = entry.level();
                var candidates = filtered.stream()
                        .filter(candidate -> candidate.level() == level && candidate.place().origin() == null)
                        .toList();
                if (candidates.isEmpty()) {
                    candidates = filtered;
                }
                // A table reachable from itself registers one occurrence per hop around the cycle, for instance an
                // entity holding a foreign key on a record that refers back to that entity. Resolving by type then
                // yields the occurrence that was navigated to, since every other one is only reachable by passing
                // that same table again. Occurrences that are genuinely distinct, such as two foreign keys onto the
                // same table from different branches, pass nothing twice and stay ambiguous.
                var withoutRepeat = findOccurrenceWithoutRepeatedTable(candidates, level);
                if (withoutRepeat == null) {
                    throw multipleFoundException(table, place.path(), candidates);
                }
                entry = withoutRepeat;
            }
        }
        return Optional.of(use(table, entry.alias(), mapperAtLevel(entry.level())));
    }

    /**
     * Records the table an alias belongs to as referenced at the level that registers it, unless the resolution only
     * asks what the query holds.
     *
     * @param table the table.
     * @param alias the alias of the table.
     * @param level the nesting level that registers the alias.
     * @return the alias.
     */
    private String use(Class<? extends Data> table, String alias, AliasMapper level) {
        if (recordsUse) {
            level.tableUse.addReferencedTable(table, alias);
        }
        return alias;
    }

    /**
     * Resolves aliases without recording the tables they belong to as referenced. The caller asks what the query holds
     * and reads no column of it, so a derived join that nothing else references stays out of the statement.
     *
     * @param resolution the resolution.
     * @return what the resolution returns.
     * @param <T> what the resolution returns.
     * @throws SqlTemplateException if the resolution fails.
     */
    <T> T withoutUse(Resolution<T> resolution) throws SqlTemplateException {
        boolean recorded = recordsUse;
        recordsUse = false;
        try {
            return resolution.resolve();
        } finally {
            recordsUse = recorded;
        }
    }

    public String generateAlias(Class<? extends Data> table,
                                @Nullable String path,
                                SqlDialect dialect) throws SqlTemplateException {
        return generateAlias(table, path, null, null, dialect);
    }

    public String generateAlias(Class<? extends Data> table,
                                @Nullable String path,
                                @Nullable Class<? extends Data> autoJoinTable,
                                @Nullable String autoJoinAlias,
                                SqlDialect dialect) throws SqlTemplateException {
        return generateAlias(table, Place.at(path), autoJoinTable, autoJoinAlias, dialect);
    }

    /**
     * Generates and registers the alias of an occurrence of a table.
     *
     * @param table the table.
     * @param place the place of the occurrence.
     * @param autoJoinTable the table the occurrence is joined from, when the join is derived and pruned unless
     *                      referenced; {@code null} for an occurrence that is always rendered.
     * @param autoJoinAlias the alias of the table the occurrence is joined from, or {@code null}.
     * @param dialect the SQL dialect, which makes the alias safe to render.
     * @return the generated alias.
     * @throws SqlTemplateException if no alias could be generated.
     */
    public String generateAlias(Class<? extends Data> table,
                                Place place,
                                @Nullable Class<? extends Data> autoJoinTable,
                                @Nullable String autoJoinAlias,
                                SqlDialect dialect) throws SqlTemplateException {
        String alias = generateAlias(table,
                proposedAlias -> aliases().noneMatch(proposedAlias::equals), dialect);    // Take all aliases into account to prevent unnecessary shadowing.
        if (alias.isEmpty()) {
            throw new SqlTemplateException("Failed to generate alias for %s.".formatted(table.getSimpleName()));
        }
        if (autoJoinTable != null && autoJoinAlias != null) {
            tableUse.addAutoJoinTable(table, alias, autoJoinTable, autoJoinAlias);
        } else {
            tableUse.addReferencedTable(table, alias);
        }
        aliasMap.computeIfAbsent(table, ignore -> new LinkedHashSet<>()).add(new TableAlias(table, place, alias));
        return alias;
    }

    public void setAlias(Class<? extends Data> table, String alias, @Nullable String path) throws SqlTemplateException {
        if (!aliasMap.computeIfAbsent(table, ignore -> new LinkedHashSet<>()).add(new TableAlias(table, Place.at(path), alias))) {
            // Only detect duplicated aliases at the same level.
            throw new SqlTemplateException("Alias already exists for table %s.".formatted(table.getSimpleName()));
        }
    }

    /**
     * Records that the table is joined explicitly under the alias, which a path rooted at the table then starts
     * from: the occurrences the path reaches are derived from the join and registered with the alias as their origin.
     *
     * @param table the explicitly joined table.
     * @param alias the alias of the join, registered for the table already.
     */
    public void addJoinAlias(Class<? extends Data> table, String alias) {
        joinAliases.computeIfAbsent(table, ignore -> new LinkedHashSet<>()).add(alias);
    }

    /**
     * Records that the explicit join under {@code origin} matches a row by a foreign key of the joined table, so a path
     * from the joined table through that key names the table of that row and, beneath it, the occurrences the paths of
     * that table reach, instead of occurrences of their own. The paths of an earlier joined table are registered, and
     * its own redirect is recorded, before this is called.
     *
     * @param origin the alias of the explicitly joined table.
     * @param matched the row that the join matches.
     * @param alias the alias of the table of that row.
     * @param conditionOnly whether this holds for the condition of the join only, which the matched rows have to meet.
     */
    void addRedirect(String origin, MatchedRow matched, String alias, boolean conditionOnly) throws SqlTemplateException {
        var target = matched.ownTable() ? null : alias;
        var reached = new HashSet<String>();
        for (var aliases : aliasMap.values()) {
            for (var registered : aliases) {
                if (registered.place().path() != null && Objects.equals(registered.place().origin(), target)) {
                    reached.add(registered.place().path());
                }
            }
        }
        for (var redirect : redirects) {
            if (redirect.origin().equals(target) && !redirect.conditionOnly()) {
                reached.add(redirect.prefix());
                redirect.paths().forEach(path -> reached.add(redirect.prefix() + "." + path));
            }
        }
        var paths = new HashSet<String>();
        for (var path : reached) {
            if (queryTables.reaches(matched.table(), matched.referenced(), path)) {
                paths.add(path);
            }
        }
        redirects.add(new Redirect(origin, matched.key().name(), matched.table(), matched.referenced(), paths, alias, target,
                conditionOnly));
    }

    /**
     * Returns whether a path from an explicitly joined table names an occurrence that the paths of the row its join
     * matched reach.
     *
     * @param table the table at the path.
     * @param origin the alias of the explicitly joined table.
     * @param path the path from the joined table.
     */
    boolean isRedirected(Class<? extends Data> table, String origin, String path) {
        return redirectedAliasEntries(table, new Place(path, origin, null), 0).findAny().isPresent();
    }

    private String generateAlias(Class<? extends Data> table,
                                 Predicate<String> tester,
                                 SqlDialect dialect) throws SqlTemplateException {
        String alias;
        int counter = 0;
        var aliases = new HashSet<>();
        do {
            alias = tableAliasResolver.resolveTableAlias(table, counter++);
            if (alias.isEmpty()) {
                break;
            }
            if (!aliases.add(alias)) {
                throw new SqlTemplateException("Table alias returns the same alias %s multiple times.".formatted(alias));
            }
            alias = dialect.getSafeIdentifier(alias);   // As it is rendered, and as the other aliases are held.
        } while (!tester.test(alias));
        if (alias.isEmpty()) {
            throw new SqlTemplateException("Table alias for %s is empty.".formatted(table.getSimpleName()));
        }
        return alias;
    }

    static SqlTemplateException multiplePathsFoundException(Class<?> table, List<String> paths) {
        paths = paths.stream().filter(Objects::nonNull).distinct().map("'%s'"::formatted).toList();
        if (paths.isEmpty()) {
            return new SqlTemplateException("Multiple paths found for %s.".formatted(table.getSimpleName()));
        }
        if (paths.size() == 1) {
            return new SqlTemplateException("Multiple paths found for %s. Specify path %s to uniquely identify the table.".formatted(table.getSimpleName(), paths.getFirst()));
        }
        return new SqlTemplateException("Multiple paths found for %s in table graph. Specify one of the following paths to uniquely identify the table: %s.".formatted(table.getSimpleName(), String.join(", ", paths)));
    }
}
