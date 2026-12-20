import Tabs from '@theme/Tabs';
import TabItem from '@theme/TabItem';

# Search

Most applications have a search box somewhere: a customer list searched by name and city, a vet's front desk looking up an owner by the name of their pet. The box hands the application whatever the user typed: several words, in any case, perhaps a quoted phrase or a stray `%`. Storm turns that input into a predicate the query builder takes like any other, matched the same way on every database, so the application passes the input through as it arrives, with no splitting, escaping or lowering of its own.

| You are building | Use |
|------------------|-----|
| A search results page: the user submits a few words, and every word narrows the results | [`search`](#searching-text) |
| A type-ahead or auto-complete box that queries as the user types | [`suggest`](#suggestions-as-the-user-types), with a limit |
| A column that should match a word as a prefix or as the whole value, or a column where a word should match inside a compound | [a match form per column](#match-forms) |
| Words such as "van" or "the" that occur in most rows and narrow nothing | [a set of words to ignore](#ignoring-words) |
| A search that also matches related rows, such as an owner found by a pet's name | [`search` with a semi-join](#searching-related-rows) |
| Results with the best matches on top, such as an exact name before a partial one | [`orderFirst`](#ranking-the-matches) |
| A search where "muller" finds "Müller" | [`SqlFunction`](#ignoring-accents) over an accent-removing function |

A search that is fast on test data can read every row of a production-sized table; [Indexing a Search](#indexing-a-search) covers the index that keeps it fast, and [Large Tables Without a Substring Index](#large-tables-without-a-substring-index) the table that stands in for one.

## Searching Text

A search results page takes the words the user submitted and shows the rows that match all of them. Every word should match somewhere: `davis madison` finds Harold Davis of Madison through the last name and the city, so the user narrows the results by typing more of what they remember, in any order. `search` takes the input as the box receives it and one or more text columns:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
val owners = orm.entity(Owner::class)
    .select()
    .where(search(input, Owner_.lastName, Owner_.address.city.name))
    .resultList
```

`search` returns a predicate like the infix functions do, so it combines with them: `search(input, Owner_.lastName) and (Owner_.address.postalCode startsWith "53")`.

</TabItem>
<TabItem value="java" label="Java">

```java
List<Owner> owners = orm.entity(Owner.class)
    .select()
    .where(it -> it.search(input, Owner_.lastName, Owner_.address.city.name))
    .getResultList();
```

`search` returns a predicate like `where` does, so it combines with `.and()` and `.or()`: `it.search(input, Owner_.lastName).and(it.where(Owner_.address.postalCode, STARTS_WITH, "53"))`.

</TabItem>
</Tabs>

Every word must occur in at least one of the columns, ignoring case and matched as literal text, as `CONTAINS_IGNORE_CASE` matches it. The predicate is an AND over the words of an OR over the columns, the same statement on every database:

```sql
WHERE (LOWER(o.last_name) LIKE LOWER(?) ESCAPE '!' OR LOWER(c.name) LIKE LOWER(?) ESCAPE '!')
  AND (LOWER(o.last_name) LIKE LOWER(?) ESCAPE '!' OR LOWER(c.name) LIKE LOWER(?) ESCAPE '!')
```

| Input | Words |
|-------|-------|
| `davis madison` | `davis`, `madison` |
| `"van der" berg` | `van der`, `berg`: a quoted phrase is one word |
| `"van der` | `van der`: a quote at the start of a word opens a phrase that runs to the next quote, or to the end of the input while the user is still typing it |
| `50% a_b 12"` | `50%`, `a_b`, `12"`, matched literally: a quote inside a word is an ordinary character |
| empty or blank | none: the predicate matches every row |

`search` and `suggest` read the input the same way, so a box that suggests while typing and searches on Enter sees the same words in both. `search` matches words; it does not rank the rows it finds, and it does not stem words the way a full-text index does. To put the closest matches first, see [Ranking the Matches](#ranking-the-matches). Accents follow the column's collation; see [Ignoring Accents](#ignoring-accents).

## Suggestions as the User Types

A type-ahead box queries as the user types and shows a handful of matches under the input: the user types `van b` on the way to `van den berg`, and the box queries along the way. A debounce, which waits for a short pause in typing before it queries, keeps that to a few queries rather than one per keystroke, but the pauses still fall on unfinished words. Those queries run far more often than a search page's, on inputs such as `va` or `van b`, so each one must stay cheap however little has been typed. Such a box uses `suggest` instead of `search`. It takes the same input and columns, and matches every word at the start of a word: the start of the value, or the text after a space or a punctuation character that joins or separates words. An empty input matches no rows, and so does one of a single character, so the box never fetches and sorts a whole table on the first keystroke.

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
val suggestions = orm.entity(Owner::class)
    .select()
    .where(suggest(input, Owner_.lastName, Owner_.firstName))
    .limit(6)
    .resultList
```

</TabItem>
<TabItem value="java" label="Java">

```java
List<Owner> suggestions = orm.entity(Owner.class)
    .select()
    .where(it -> it.suggest(input, Owner_.lastName, Owner_.firstName))
    .limit(6)
    .getResultList();
```

</TabItem>
</Tabs>

The two functions read the input alike and differ in what they do with it, the same on every database:

| Input | `search` | `suggest` |
|-------|----------|-----------|
| `van b` | both words, anywhere | both words, at the start of a word: "Van den Berg", not "Sullivan" |
| `van` | `van` anywhere: "Van den Berg" and "Sullivan" | `van` at the start of a word: "Van den Berg" |
| `va` | `va` as the start of the value, a short word alone; see [Short Words](#short-words) | `va` as the start of the value: "Van den Berg", not "Sullivan" nor "De Vaal" |
| `van d` | both words, anywhere | `van` at a word start; `d` at a word start on the rows `van` found |
| `v` | no rows: one character matches too many | no rows |
| empty or blank | every row | no rows |

The two functions share everything else: the match forms, the short-word rules and fallbacks, and the words to ignore. They differ in two defaults only. The empty-input contract is why both exist. A results page with an empty box lists everything; a suggestion box with an empty box lists nothing. The default match form follows the situation: a person typing into a box types the start of a word, in any order, so `suggest` matches word starts, and a submitted search should find every row the words occur in, so `search` matches anywhere. Either function takes another form per column; see [Match Forms](#match-forms).

A word starts the value or follows a space, a hyphen, an apostrophe, an opening parenthesis, a slash, a colon, a period or a comma, so `marie` suggests "Anne-Marie", `brien` "O'Brien" and `john` "St. John". The same set applies on every database. A word does not match inside a compound: `son` does not suggest "Davidson", and `berg` not "Lindberg", although the search page the box leads to finds both through `search`. Where matches inside a word matter for a column, state `anywhere` for that column and keep the word start for the others; see [Match Forms](#match-forms).

Each database renders the word start in its own way, and finds the same rows: one regular expression where it has the operator, which PostgreSQL's trigram index serves as it serves a `LIKE`, and `LIKE` patterns elsewhere.

## Short Words

A word shorter than three characters matches too many rows on its own: `de` and `va` each start a word in a sizeable part of the names in a directory, and inside words `va` matches "Sullivan" and "Nevada" too. `search` and `suggest` handle short words alike, the same on every database, by the length each column states, its `minLength`: three characters for `anywhere` and `wordStart`, and two for `prefix`, `exact` and their `IgnoreCase` forms, which match the start or the whole of the value and so are narrow on their own.

- **Until a word reaches a column's length, the column matches the whole input as one word in its fallback**, by default as the start of the value, ignoring case: `de va` finds "De Vaal", `up` finds "Upton" but not "Van Upton". The words are joined by one space, an ignored word among them. A `prefix` or `exact` column has no fallback: it takes words of two characters in its form. An input of one character matches no rows. A column states another fallback; see [Fallbacks](#fallbacks).
- **Once a word reaches the length, the column takes every word in its form, a shorter word tested only on the rows the longer word found**: `van d` matches `van` at a word start and tests `d` on those rows alone.
- **A column of a related table takes no fallback.** The row's own columns answer a short input cheaply, but a column of a related table matches broadly and its matches rank below the row's own: `le` starts the names of many pets whose owners never reach the top of the list, and reading them costs the box more than the owner's name does. `withoutFallback()` keeps such a column out until a word reaches its length:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
val owners = orm.entity(Owner::class)
    .select()
    .semiJoin<Pet>().on<Owner>()
    .where(suggest(input, wordStart(Owner_.lastName), wordStart(Pet_.name).withoutFallback()))
    .limit(6)
    .resultList
```

</TabItem>
<TabItem value="java" label="Java">

```java
import static st.orm.Match.*;

List<Owner> owners = orm.entity(Owner.class)
    .select()
    .semiJoin(Pet.class).on(Owner.class)
    .where(it -> it.suggest(input, wordStart(Owner_.lastName), wordStart(Pet_.name).withoutFallback()))
    .limit(6)
    .getResultList();
```

</TabItem>
</Tabs>

| Input | Columns that take part |
|-------|------------------------|
| `le` | the last name, as the start of the value; the pets are not read |
| `leo` | the last name and the pet names, at a word start |
| `da max` | both words on both columns, `da` on the rows `max` found |
| `da` with neither column taking a fallback | none: no rows |

Until a word reaches its length, a column without a fallback takes no part in the statement, its related table with it. The semi-join on the pets is there to supply matches, not to require a pet, so it goes too, with any condition on the join, and an owner without pets is found through their own name for `le` as they are for `leo`. A longer length, `wordStart(Pet_.name, minLength = 4)`, keeps a column in its fallback, or out, for longer words, and `minLength = 0` takes every word in its form, however short. Columns reach their length apart: for `leo`, the last name may take the word while a pet name of length four takes the whole input in its fallback, and a row matches through either. An input no column takes matches no rows.

### Fallbacks

Each match states how its column takes the whole input while no word reaches its `minLength`: its fallback. The factories of `anywhere` and `wordStart` state one, the start of the value ignoring case, `prefixIgnoreCase` on the same column, taking an input of at least two characters. It compares the lowered column as they do, so the index that serves them serves it. A fallback only earns its place where it is narrower than the form, so `prefix`, `exact` and their `IgnoreCase` forms have none. To match a short word in the form itself, lower the length rather than the fallback:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
val owners = orm.entity(Owner::class)
    .select()
    .where(suggest(input, wordStart(Owner_.lastName, minLength = 2)))
    .limit(6)
    .resultList
```

</TabItem>
<TabItem value="java" label="Java">

```java
import static st.orm.Match.*;

List<Owner> owners = orm.entity(Owner.class)
    .select()
    .where(it -> it.suggest(input, wordStart(Owner_.lastName, 2)))
    .limit(6)
    .getResultList();
```

</TabItem>
</Tabs>

A two-letter word then matches the last name at every word start, so `up` suggests "Van Upton" too, at the cost of more rows to sort for every keystroke; one letter still takes the default fallback, which matches no rows. `withFallback` states another match for the whole input, such as a `prefix` match on a column that compares case-insensitively on its own, a stored lowered column declared as a [query column](entities.md#query-columns), which an ordinary index serves. The fallback's `minLength` applies to the whole input: `withFallback(prefix(col, 2))` takes two characters and `withFallback(prefix(col, 1))` suggests from the first keystroke. A fallback's own fallback takes no part.

## Ignoring Words

A word the index serves can be as useless as a short one when it occurs in a large share of the rows: `van` is three characters, so a trigram index serves it, but it starts a large share of the last names in some countries. It hurts both functions:

- **It narrows nothing and costs the most.** Matched anywhere, `van` also occurs inside "Sullivan" and "Donovan", so the index rules out few rows for it, and the statement spends most of its time testing it. Typed alone into a suggestion box, it returns a page of noise.
- **It drops rows that lack it.** Every word must match, so `van berg` misses "Berg" and "Berger", which have no "van" in any column.

Which words those are depends on the column's content, `van`, `de` and `der` for Dutch last names, `the` and `of` for titles, so the application names them, as it names the columns. `search` and `suggest` take the words to ignore after the input, in every overload:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
val nameNoise = setOf("van", "de", "der", "den")

val owners = orm.entity(Owner::class)
    .select()
    .where(search(input, nameNoise, Owner_.lastName, Owner_.address.city.name))
    .resultList

val suggestions = orm.entity(Owner::class)
    .select()
    .where(suggest(input, nameNoise, wordStart(Owner_.lastName), wordStart(Owner_.firstName)))
    .limit(6)
    .resultList
```

</TabItem>
<TabItem value="java" label="Java">

```java
import static st.orm.Match.*;

private static final Set<String> NAME_NOISE = Set.of("van", "de", "der", "den");

List<Owner> owners = orm.entity(Owner.class)
    .select()
    .where(it -> it.search(input, NAME_NOISE, Owner_.lastName, Owner_.address.city.name))
    .getResultList();

List<Owner> suggestions = orm.entity(Owner.class)
    .select()
    .where(it -> it.suggest(input, NAME_NOISE, wordStart(Owner_.lastName), wordStart(Owner_.firstName)))
    .limit(6)
    .getResultList();
```

</TabItem>
</Tabs>

An ignored word takes no part in the predicate, compared ignoring case as the words themselves match. An input without a remaining word matches as an empty input does: every row for `search`, no rows for `suggest`. Where the input matches as one word in a fallback, an ignored word keeps its place in it, as typed: with `van` ignored, `van da` still finds "Van Dam". The ignored words apply to bare words only: a quoted word is an explicit request, and is never ignored. A [ranking](#ranking-the-matches) over the input still sees the whole input, ignored words included.

| Input | Words matched | `search` | `suggest` |
|-------|---------------|----------|-----------|
| `van berg` | `berg` | "Van den Berg", "Berg", "Berger", "Lindberg" | "Van den Berg", "Berg", "Berger" |
| `Van` | none | every row | no rows |
| `van da` | `da`, shorter than three characters | `van da` as the start of the value: "Van Dam" | the same |
| `"van"` | `van`: quoted, so it counts | `van` anywhere | `van` at a word start |
| `"van der"` | `van der`: the phrase is one word | `van der` anywhere | `van der` at a word start |

The set is a constant next to the box that uses it, typed by hand for most boxes. Where the table is large enough to measure, a query over the column counts the words, and the set holds those that occur in a large share of the rows.

## Match Forms

Each column states how a word matches it. The plain overloads use one form for every column, the default of the function; the overloads that take a match per column state the form for each, through the `anywhere`, `wordStart`, `prefix`, `prefixIgnoreCase`, `exact` and `exactIgnoreCase` factories. A call is either all defaults or all stated.

| Match | A typed word matches | Renders | Default for |
|-------|----------------------|---------|-------------|
| `anywhere` | anywhere in the value | `LOWER(col) LIKE '%berg%'` | `search` |
| `wordStart` | the start of any word in the value | one regular expression, or `LOWER(col) LIKE 'berg%'` and a `LIKE` per separator, as the database has it | `suggest` |
| `prefix` | the start of the value | `col LIKE 'berg%'`, the column bare and the word lowered | |
| `exact` | the whole value | `col = 'berg'`, the column bare and the word lowered | |
| `prefixIgnoreCase` | the start of the value | `LOWER(col) LIKE 'berg%'` | fallback of `anywhere` and `wordStart` |
| `exactIgnoreCase` | the whole value | `LOWER(col) = 'berg'` | |

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
val suggestions = orm.entity(Owner::class)
    .select()
    .where(suggest(input, wordStart(Owner_.lastName), wordStart(Owner_.firstName), exact(Owner_.telephone)))
    .orderFirst(Owner_.lastName startsWithIgnoreCase input)
    .orderBy(Owner_.lastName)
    .limit(8)
    .resultList
```

</TabItem>
<TabItem value="java" label="Java">

```java
import static st.orm.Match.*;

List<Owner> suggestions = orm.entity(Owner.class)
    .select()
    .where(it -> it.suggest(input, wordStart(Owner_.lastName), wordStart(Owner_.firstName), exact(Owner_.telephone)))
    .orderFirst(it -> it.where(Owner_.lastName, STARTS_WITH_IGNORE_CASE, input))
    .orderBy(Owner_.lastName)
    .limit(8)
    .getResultList();
```

</TabItem>
</Tabs>

A word typed into that box matches the start of a word of a name, or a whole telephone number, which an ordinary index over the number serves. Every form compares ignoring case and matches the word as literal text, and the rows found are the same on every database. A phrase is one word in every form: `wordStart` with `"van der"` matches a value with a word starting `van der`, and `exact` with `"van der berg"` the value `van der berg`.

- **`anywhere` and `wordStart`** lower the column, so the index that serves them is one built for substring matching over `LOWER(col)`; see [Indexing a Search](#indexing-a-search). A word at a word start is a word anywhere with a separator in front of it, so the same index serves both.
- **`prefix` and `exact`** leave the column bare and lower the word, so an ordinary index over the column serves them: `last_name LIKE ?`, since `LOWER(last_name)` would lose the index. The column must then compare case-insensitively on its own: a case-insensitive collation, the default on MySQL, MariaDB and SQL Server and `COLLATE NOCASE` on the column on SQLite, or a stored lowered column declared as a [query column](entities.md#query-columns) on PostgreSQL, H2 and Oracle, which the lowered word matches as typed. A `prefix` or `exact` match on a column that compares case-sensitively never matches a value with an upper-case letter.
- **`prefixIgnoreCase` and `exactIgnoreCase`** lower the column too, so they match any column as stored, served by an index over `LOWER(col)`: the substring index of `anywhere` and `wordStart`, or an ordinary index over the expression. They are `prefix` and `exact` for a column that compares case-sensitively, as `startsWithIgnoreCase` and `eqIgnoreCase` are to `startsWith` and `eq`.
- **A match composes with a [`SqlFunction`](#ignoring-accents)**: `wordStart(foldAccents(Owner_.lastName))` in Kotlin, `wordStart(foldAccents.apply(Owner_.lastName))` in Java, matches the folded name, and the index is built over the same expression.
- **A match also states the shortest word its column takes in its form**, `minLength`, three for `anywhere` and `wordStart` and two for the others by default, and how its column takes a shorter input, its fallback; see [Short Words](#short-words).
- **A match is not a path**, so only `search` and `suggest` take it; an operator takes the column. `orderFirst` takes either: an operator on the column, or a `search` or `suggest` with its matches; see [Ranking by What Matched](#ranking-by-what-matched).

## Searching Related Rows

Sometimes the user remembers something about a related row rather than the row itself: the front desk knows the dog is called Leo, not the owner's last name. To search the rows related to each row, semi-join the related table and name its column next to the row's own. Every owner comes back once, however many pets match:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
val owners = orm.entity(Owner::class)
    .select()
    .semiJoin<Pet>().on<Owner>()
    .where(search(input, Owner_.lastName, Pet_.name))
    .resultList
```

</TabItem>
<TabItem value="java" label="Java">

```java
List<Owner> owners = orm.entity(Owner.class)
    .select()
    .semiJoin(Pet.class).on(Owner.class)
    .where(it -> it.search(input, Owner_.lastName, Pet_.name))
    .getResultList();
```

</TabItem>
</Tabs>

- Each word is matched on its own, so the words may match different related rows: `leo max` finds the owner of both a Leo and a Max.
- Each word renders as an `IN` over a `UNION` of a branch per table, so each table is read through its own indexes rather than through a join of both. Where the database runs such a union once per outer row (`SqlDialect.flattensInOverUnion()`), each word renders as an `EXISTS` per table instead.
- The columns may come from several semi-joined tables. With `semiJoin<Pet>().on<Owner>()` and `semiJoin<Visit>().on<Pet>()`, `search(input, Owner_.lastName, Pet_.name, Visit_.description)` finds an owner by their name, by a pet's name or by what a visit was about, so `vaccination` finds the owners whose pets came in for one although no name says so. Each word matches a row of any of the tables, and renders as one `IN` over a `UNION` with a branch per table, so each table is read through its own indexes.
- Whether a semi-join filters the rows or supplies matches is decided by the query as written. A semi-join whose column the search names supplies matches: an owner without pets is still found through their own name, for every input. A related column usually takes no fallback, since its matches rank below the row's own and cost the most to read: `anywhere(Pet_.name).withoutFallback()` keeps `le` from adding every owner of a pet whose name starts with it to the owners named "Le", and the pets join in from `leo`. The length applies per column, for `search` as for `suggest`; see [Short Words](#short-words).
- A condition on the join limits which related rows a word may match. `semiJoin<Visit>().on(Pet::class, Visit_.visitDate greaterEq lastYear)` with `search(input, Owner_.lastName, Visit_.description)` matches a word against the names and the visits of the past year, and an index limited to those rows serves it.
- `search` and `suggest` filter rows in `where` and in the condition of a `semiJoin` or `antiJoin`, and rank the rows found in `orderFirst`; see [Ranking by What Matched](#ranking-by-what-matched). `having` and the condition of a join that adds rows refuse them.

See [Filtering by Related Rows](queries.md#filtering-by-related-rows) for how semi-joins answer conditions in general.

## Ranking the Matches

A user who types `davis` into an owner search expects "Davis" at the top, then "Davison", then the rest, not whatever order the database happens to return. `search` and `suggest` decide which rows match, not which come first. What counts as the best match is the application's to say, so the ordering is stated with [`orderFirst`](queries.md#ordering) and the same predicates the WHERE clause takes. A name equal to the input first, a name starting with it next, then alphabetically:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
val suggestions = orm.entity(Owner::class)
    .select()
    .where(suggest(input, Owner_.lastName, Owner_.firstName))
    .orderFirst(Owner_.lastName eqIgnoreCase input)
    .orderFirst(Owner_.lastName startsWithIgnoreCase input)
    .orderBy(Owner_.lastName)
    .limit(6)
    .resultList
```

</TabItem>
<TabItem value="java" label="Java">

```java
List<Owner> suggestions = orm.entity(Owner.class)
    .select()
    .where(it -> it.suggest(input, Owner_.lastName, Owner_.firstName))
    .orderFirst(it -> it.where(Owner_.lastName, EQUALS_IGNORE_CASE, input))
    .orderFirst(it -> it.where(Owner_.lastName, STARTS_WITH_IGNORE_CASE, input))
    .orderBy(Owner_.lastName)
    .limit(6)
    .getResultList();
```

</TabItem>
</Tabs>

```sql
ORDER BY CASE WHEN LOWER(o.last_name) = LOWER(?) THEN 0 ELSE 1 END,
         CASE WHEN LOWER(o.last_name) LIKE LOWER(?) ESCAPE '!' THEN 0 ELSE 1 END,
         o.last_name
```

The operators match the input as they do in a WHERE clause: ignoring case, and literally, so `%` and `_` in the input are not wildcards. Combine predicates with `or` to rank by several columns, such as a last name and a first name. The input is compared whole, as typed; trim it, or collapse its spaces, where the box may hold more than one between words.

- No index serves the sort: the database evaluates each key for every row the query finds and sorts them all, even with a limit. After a search, which finds few rows, that costs what any ordering of the matches costs.
- Rank by the columns of the queried table and of joined tables. A semi-joined table adds no columns to the query, so its columns, such as the name of a pet an owner was found by, cannot rank it; Storm refuses them. To order by a value of the related rows, such as the latest visit of an owner's pets, see [Ordering by Related Rows](queries.md#ordering-by-related-rows).
- A keyset `scroll` follows `orderFirst`, so search results can be read a window at a time; see [Ranking Before the Sort Fields](pagination-and-scrolling.md#ranking-before-the-sort-fields).
- A `distinct` query cannot be ranked, since the database orders a distinct result only by the columns it selects. A search over related rows uses a semi-join, which needs no `distinct`.

### Ranking by What Matched

A search over several columns finds a row through any of them, and the list usually wants the rows found through the main column first: the owners whose own name matches before the owners found through a pet. `orderFirst` takes a `search` or `suggest` for that, naming the columns whose matches come first:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
val suggestions = orm.entity(Owner::class)
    .select()
    .semiJoin<Pet>().on<Owner>()
    .where(suggest(input, Owner_.lastName, Pet_.name))
    .orderFirst(Owner_.lastName eqIgnoreCase input)
    .orderFirst(suggest(input, Owner_.lastName))
    .orderBy(Owner_.lastName, Owner_.id)
    .limit(8)
    .resultList
```

</TabItem>
<TabItem value="java" label="Java">

```java
List<Owner> suggestions = orm.entity(Owner.class)
    .select()
    .semiJoin(Pet.class).on(Owner.class)
    .where(it -> it.suggest(input, Owner_.lastName, Pet_.name))
    .orderFirst(it -> it.where(Owner_.lastName, EQUALS_IGNORE_CASE, input))
    .orderFirst(it -> it.suggest(input, Owner_.lastName))
    .orderBy(Owner_.lastName, Owner_.id)
    .limit(8)
    .getResultList();
```

</TabItem>
</Tabs>

| Owner, for the input `leon` | Found through | Listed |
|-----------------------------|---------------|--------|
| Leon | their own name, whole | first |
| De Leon, Leonard | their own name, at the start of a word | next |
| Davis, owner of a pet named Leon | the pet | last |

- The search ranks as it filters: by the same words, words to ignore, lengths and fallbacks. The ranking therefore agrees with what the WHERE clause found for every input, `van b` and a single `le` included, where an operator compares the input whole.
- Each column ranks in its match form, which may differ from the form it filters in. A box that matches `anywhere(Owner_.lastName)` and ranks with `wordStart(Owner_.lastName)` lists "De Leon" above "Napoleon". The words that start a word are Storm's to decide, in the ranking as in the filter.
- The search names columns the query can order by, those of the queried table and of joined tables, as any `orderFirst` does.
- A ranking is evaluated on the rows the query found, so its columns need no index for it.
- An input without a word to match, such as an empty box, tells no row from another. The search then adds no key, and the keys after it order the list.

## Indexing a Search

`search`, `suggest` and the `IGNORE_CASE` text operators compare a lowered expression against a pattern that may start anywhere: `LOWER(column) LIKE LOWER('%word%')`, or the word-start form with a separator in front of the word. A B-tree index orders values from their first character, so it serves neither the lowered expression nor a match inside a value. An index already on the column goes unused, and every search reads every row of each table it names, lowering each value as it goes. Lowering text under a linguistic collation is often the larger part of that cost, so a search that answers at once on test data can take seconds on a production-sized table.

What serves the statement is the database's index for substring matching, a trigram or n-gram index, created over the same expression the statement compares: `LOWER(column)`, not the column itself. Storm renders the predicate the same way on every database, so the index matches it without a change to the query. A `prefix` or `exact` match needs no such index: an ordinary index over the bare column serves it, on every database. `prefixIgnoreCase` and `exactIgnoreCase` compare `LOWER(column)`, which the same substring index serves, or an ordinary index over the expression.

- Index every column the search names, including the columns of a semi-joined table and of a table reached through a path. The statement matches each word against each column, and a column without the index keeps its table's scan.
- Index the expression exactly as the statement renders it. An index on the plain column, or on another case function, does not match `LOWER(column)`, and the plan falls back to reading every row.
- A word shorter than the index's gram, usually three characters, cannot use it. A column's `minLength` keeps such a word off the index, three by default for `anywhere` and `wordStart` on every database: `search` and `suggest` test a word shorter than the length only on the rows its longer words found, as an `EXISTS` over the related rows of each, so it reads no table in full and the rows found are the same, and an input of short words alone matches as one word in the fallback, by default as the start of the value, which the same index serves.
- Read the query plan on production-sized data to confirm that each table is read through its index. On a small table the planner may read every row regardless, because that is cheaper there.
- Read the plan of the statement as the application sends it, with the word as a bind parameter, not with the word written into the SQL. A driver that prepares a statement once for many executions lets the database plan it once for every value, and that plan cannot see the word, so it cannot tell a rare word from a common one. A search that also orders by an indexed column and takes the first few rows, as a list of suggestions does, is then read in that column's order, testing every row until enough match, while the same statement planned for its word takes a few rows from the substring index. Where the plans differ, have the search planned for its values: most drivers and databases have a setting that stops a statement from being prepared, or that plans each execution for its parameters.
- Refresh the table's statistics after creating the index on a table that already holds data; a planner without statistics for the indexed expression may keep reading every row. Where a rare word is still estimated to match many rows, a larger statistics sample for the indexed expression brings the estimate down.
- Keep the predicate. A case-sensitive operator reads every row as well and changes what matches; an `ILIKE` or a case function in a template reads every row just the same.
- Where the database has no substring index, reading every row is what a match anywhere or at a word start costs. Narrow the rows with a selective predicate first, keep the searched table small, match whole words through the database's full-text search in a [SQL template](sql-templates.md), or stand a word-suffix table in for the index; see [Large Tables Without a Substring Index](#large-tables-without-a-substring-index).

A search that reads every row shows up under `st.orm.sql.slow` once its database time passes the threshold; see [The Slow Statement Log](sql-logging.md#the-slow-statement-log). With the [schema loaded](advice.md#loading-the-schema), the line carries [`unindexed-search` advice](advice.md#unindexed-search) for each searched column no index serves in its match form: no index leads with a column a prefix or exact match compares, or none starts with an expression where the match compares the lowered column. It names what serves the form.

## Large Tables Without a Substring Index

On a database without a substring index, a match anywhere or at a word start reads the table in full, which a small table affords and a large one does not. A word-suffix table stands in for the index: one row per word start of the value, holding the text from that word to the end, which a `prefix` match finds through an ordinary index. "Van der Berg" yields three rows, `van der berg`, `der berg` and `berg`, so `berg` is then a prefix of one of them. The rows split on the same separators `wordStart` recognizes, so `prefix` over the suffix table finds the rows `wordStart` finds on a database that has the index.

The table holds the suffixes of the owners' last names, with an ordinary index over the suffix and a case-insensitive collation on it, here MySQL's, so the lowered word matches the suffix as stored. On a database whose collations compare case-sensitively, the procedure stores the suffix lowered and the index serves it the same way. A procedure writes the suffixes of one owner, and a trigger per write keeps the table filled:

```sql
CREATE TABLE owner_name_suffix (
    owner_id INT NOT NULL,
    suffix VARCHAR(255) NOT NULL COLLATE utf8mb4_0900_ai_ci,
    INDEX owner_name_suffix_idx (suffix),
    FOREIGN KEY (owner_id) REFERENCES owner (id) ON DELETE CASCADE
);

CREATE PROCEDURE owner_name_suffixes(IN p_owner_id INT, IN p_name VARCHAR(255))
BEGIN
    DECLARE p INT DEFAULT 1;
    DELETE FROM owner_name_suffix WHERE owner_id = p_owner_id;
    WHILE p <= CHAR_LENGTH(p_name) DO
        IF LOCATE(SUBSTRING(p_name, p, 1), ' -''(/:.,') = 0
                AND (p = 1 OR LOCATE(SUBSTRING(p_name, p - 1, 1), ' -''(/:.,') > 0) THEN
            INSERT INTO owner_name_suffix (owner_id, suffix) VALUES (p_owner_id, SUBSTRING(p_name, p));
        END IF;
        SET p = p + 1;
    END WHILE;
END;

CREATE TRIGGER owner_name_suffix_insert AFTER INSERT ON owner FOR EACH ROW CALL owner_name_suffixes(NEW.id, NEW.last_name);
CREATE TRIGGER owner_name_suffix_update AFTER UPDATE ON owner FOR EACH ROW CALL owner_name_suffixes(NEW.id, NEW.last_name);
```

A backfill runs the same split once over the rows that exist, before the triggers are created:

```sql
INSERT INTO owner_name_suffix (owner_id, suffix)
WITH RECURSIVE position AS (SELECT 1 AS p UNION ALL SELECT p + 1 FROM position WHERE p < 255)
SELECT o.id, SUBSTRING(o.last_name, p)
FROM owner o
JOIN position ON p <= CHAR_LENGTH(o.last_name)
WHERE LOCATE(SUBSTRING(o.last_name, p, 1), ' -''(/:.,') = 0
  AND (p = 1 OR LOCATE(SUBSTRING(o.last_name, p - 1, 1), ' -''(/:.,') > 0);
```

The suffix table is a related table of the owner, so the search semi-joins it and matches the word as a prefix of a suffix row; each owner comes back once, however many of their suffixes match:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
val suggestions = orm.entity(Owner::class)
    .select()
    .semiJoin<OwnerNameSuffix>().on<Owner>()
    .where(suggest(input, prefix(OwnerNameSuffix_.suffix)))
    .limit(6)
    .resultList
```

</TabItem>
<TabItem value="java" label="Java">

```java
List<Owner> suggestions = orm.entity(Owner.class)
    .select()
    .semiJoin(OwnerNameSuffix.class).on(Owner.class)
    .where(it -> it.suggest(input, prefix(OwnerNameSuffix_.suffix)))
    .limit(6)
    .getResultList();
```

</TabItem>
</Tabs>

The suffix table serves `wordStart`; a match `anywhere` has no such table, since a value has as many substrings as characters. Where a search must match inside a word on such a database, the database's full-text search in a [SQL template](sql-templates.md) is what there is.

## Ignoring Accents

Users type without accents: a search for "muller" should find "Müller", and "jose" should find "José". A search follows the column's collation for accents, as the `IGNORE_CASE` operators do. MySQL and MariaDB ignore them under their default collations, so a search there ignores them with nothing more to do. The other databases compare them as they are, so "muller" does not find "Müller". Whether a search ignores accents is therefore decided by the schema and its index, not by the application.

On those databases the database removes the accents, through a function an index is built on, applied to each searched column as a [`SqlFunction`](queries.md#sql-functions). A comparison applies the function to both sides, the column and the input, so the database folds both the same way and the application folds neither.

On PostgreSQL, `unaccent` removes the accents. It is not marked immutable, which an index requires, so the migration wraps it in a function that is, and indexes that function's result as the search compares it:

```sql
CREATE EXTENSION IF NOT EXISTS unaccent;
CREATE EXTENSION IF NOT EXISTS pg_trgm;

CREATE FUNCTION fold_accents(text) RETURNS text LANGUAGE sql IMMUTABLE PARALLEL SAFE STRICT
    RETURN public.unaccent('public.unaccent'::regdictionary, $1);

CREATE INDEX idx_owner_last_name_folded ON owner USING gin (LOWER(fold_accents(last_name)) gin_trgm_ops);
```

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
val foldAccents = SqlFunction.of<String>("fold_accents")

val owners = orm.entity(Owner::class)
    .select()
    .where(search(input, foldAccents(Owner_.lastName)))
    .orderFirst(foldAccents(Owner_.lastName) eqIgnoreCase input)
    .resultList
```

An extension property names the call after what it computes, so a query reads it as a field of the column. Declare it once, next to the function, and it applies to every text column of every entity:

```kotlin
val <T : Data> Navigable<T, String>.folded: Metamodel<T, String>
    get() = foldAccents(this)

orm.entity(Owner::class)
    .select()
    .where(search(input, Owner_.lastName.folded, Owner_.firstName.folded))
    .orderFirst(Owner_.lastName.folded eqIgnoreCase input)
    .resultList
```

</TabItem>
<TabItem value="java" label="Java">

```java
SqlFunction<String> foldAccents = SqlFunction.of("fold_accents");

List<Owner> owners = orm.entity(Owner.class)
    .select()
    .where(it -> it.search(input, foldAccents.apply(Owner_.lastName)))
    .orderFirst(it -> it.where(foldAccents.apply(Owner_.lastName), EQUALS_IGNORE_CASE, input))
    .getResultList();
```

</TabItem>
</Tabs>

The search compares `LOWER(fold_accents(o.last_name)) LIKE LOWER(fold_accents(?))`, the expression the index holds, so "muller", "Müller" and "MÜLLER" all find "Müller" through the index. The entity keeps one field for the name, which the query selects with its accents for display.

- Name the function exactly as the index does. A different function, or the same one applied in another order, is another expression, and the plan falls back to reading every row.
- The database folds the input too, with its own rules. PostgreSQL's `unaccent` maps `ø` to `o` and `æ` to `ae`, which removing combining marks in the application would leave alone; folding both sides in the database keeps the column and the input in step.
- The function receives the search pattern, wildcards included, and an accent function leaves them alone, as a function compared through a text operator must.

### Storing the Folded Text

The expression index is enough for most tables. The index finds the candidate rows, and the database then rechecks each candidate by computing `fold_accents` from the name; on a column where a common word matches many thousands of rows per keystroke, that recheck is where the time goes. Where a search stays slow for that reason, and only then, store the folded name instead of computing it per search: a generated column holds `fold_accents(last_name)`, the index is built on that column, and the entity declares it as a [query column](entities.md#query-columns), a column the search names and no row carries.

```sql
ALTER TABLE owner ADD COLUMN last_name_folded VARCHAR GENERATED ALWAYS AS (fold_accents(last_name)) STORED NOT NULL;
CREATE INDEX idx_owner_last_name_folded ON owner USING gin (LOWER(last_name_folded) gin_trgm_ops);
```

The query column names the function that computed it. A value compared with the column passes through that function, on the value side only, so the search compares `LOWER(o.last_name_folded) LIKE LOWER(fold_accents(?))`: the column as stored, which is the expression the index holds, and the input folded by the database in the same statement. The recheck reads the stored column, and a caller passes the input as it is. Applying `foldAccents` to the query column instead would fold both sides again and bring the recheck back.

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
@QueryColumn(field = "lastNameFolded", type = String::class, function = "fold_accents")
data class Owner(...) : Entity<Int>

orm.entity(Owner::class)
    .select()
    .where(search(input, Owner_.lastNameFolded))
    .orderFirst(Owner_.lastNameFolded eqIgnoreCase input)
    .resultList
```

</TabItem>
<TabItem value="java" label="Java">

```java
@QueryColumn(field = "lastNameFolded", type = String.class, function = "fold_accents")
record Owner(...) implements Entity<Integer> {}

orm.entity(Owner.class)
    .select()
    .where(it -> it.search(input, Owner_.lastNameFolded))
    .orderFirst(it -> it.where(Owner_.lastNameFolded, EQUALS_IGNORE_CASE, input))
    .getResultList();
```

</TabItem>
</Tabs>

The entity keeps one field for the name, which the query selects with its accents for display; the folded column stays out of every SELECT and INSERT, and the writes pay for the folding once per row.

## Stemming and Relevance: the Database's Own Full-Text Search

`search` matches each word as literal text: it does not stem, so `run` does not find "running", and it does not rank by relevance or tolerate typos. Most databases have a full-text search of their own that stems or ranks. Storm offers no match form for it, because what a full-text match finds depends on the database in ways the code would not show:

| | PostgreSQL | MySQL, MariaDB | Oracle |
|---|---|---|---|
| `run` finds "running" | Yes, per language configuration | No | With the `$` operator |
| Words of the input | All must match | Any may match | Read as one phrase unless joined with `AND` |
| Without its index | Matches, reading every row | The statement fails | The statement fails |
| A transaction finds the rows it wrote | Yes | Not before it commits | Not before the index synchronizes |

The predicate of each composes with a query as it is: write it as a template in `where`, next to other conditions, joins, paging and scrolling.

### PostgreSQL

Index the text for one text search configuration, here `english`:

```sql
CREATE INDEX owner_bio_fts ON owner USING GIN (to_tsvector('english', bio));
```

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
val owners = orm.entity(Owner::class)
    .select()
    .where(sql { "to_tsvector('english', ${Owner_.bio}) @@ websearch_to_tsquery('english', $input)" })
    .resultList
```

</TabItem>
<TabItem value="java" label="Java">

```java
List<Owner> owners = orm.entity(Owner.class)
    .select()
    .where(sql("to_tsvector('english', ${Owner_.bio}) @@ websearch_to_tsquery('english', ${input})"))
    .getResultList();
```

</TabItem>
</Tabs>

- **Name the configuration in the query as the index names it.** `to_tsvector(bio)` without it does not use the index, even where the default configuration is the same one.
- **`websearch_to_tsquery` reads the input as a search box receives it:** every word must match, a quoted phrase matches as a phrase, and `-word` excludes rows. Operators and quotes in the input never cause a syntax error, which they do with `to_tsquery`.
- **Relevance:** order by `ts_rank(to_tsvector('english', bio), websearch_to_tsquery('english', ?))`.

### MySQL and MariaDB

A `FULLTEXT` index on exactly the columns the predicate names:

```sql
ALTER TABLE owner ADD FULLTEXT INDEX owner_bio_ft (bio);
```

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
.where(sql { "MATCH(${Owner_.bio}) AGAINST($input IN NATURAL LANGUAGE MODE)" })
```

</TabItem>
<TabItem value="java" label="Java">

```java
.where(sql("MATCH(${Owner_.bio}) AGAINST(${input} IN NATURAL LANGUAGE MODE)"))
```

</TabItem>
</Tabs>

- **Natural language mode reads the input as plain words**, so it takes what the box received without a syntax error; any word may match. Boolean mode requires a word with `+`, but reads the input's own operators, so typed input can fail the statement.
- **No stemming:** `runs` finds "runs", not "running".
- **Short words and stop words match nothing:** words under three characters (`innodb_ft_min_token_size`) and words such as "the".
- **The index sees committed rows only.** A transaction that inserts a row and then searches for it does not find it until it commits.
- **Without the index, the statement fails.**

### Oracle

Oracle Text, which the slim container images leave out. Create the index with `SYNC (ON COMMIT)`: without it, a committed row is found only after `CTX_DDL.SYNC_INDEX` runs.

```sql
CREATE INDEX owner_bio_ctx ON owner(bio) INDEXTYPE IS CTXSYS.CONTEXT PARAMETERS ('SYNC (ON COMMIT)');
```

The predicate is `CONTAINS(bio, ?) > 0`. Its query has a language of its own, in which two plain words are a phrase and `(` is a syntax error: put each word of the input in braces and join them with `AND`, as `{kennel} AND {years}`. `$run` stems; `SCORE(1)`, with the label `1` passed as the third argument of `CONTAINS`, ranks.

### SQL Server

Full-Text Search is a component of its own, `mssql-server-fts` on Linux, which the SQL Server container image does not include. With it installed, a full-text catalog and a full-text index on the table serve the `CONTAINS` and `FREETEXT` predicates. The index fills in the background, so a new row is found after it is indexed.

### A Search Engine Next to the Database

Lucene, Elasticsearch or OpenSearch index outside the database, so their results come back as ids that no longer compose with the statement. Index from `tx.onCommit(...)` or from an outbox table that the transaction writes, query the engine for the ids, and load the rows with `findAllById`. Storm has no persistence context to notice a write, so every write path that changes the indexed columns, including updates through the query builder and SQL templates, updates the index as well.
