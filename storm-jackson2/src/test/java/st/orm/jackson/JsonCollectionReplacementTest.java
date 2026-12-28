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
package st.orm.jackson;

import static java.util.Comparator.reverseOrder;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static st.orm.core.template.ORMTemplate.of;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import st.orm.DbTable;
import st.orm.Entity;
import st.orm.Json;
import st.orm.PK;
import st.orm.PersistenceException;
import st.orm.jackson.model.Account;
import st.orm.jackson.model.Account_;
import st.orm.test.StormTest;

/**
 * A collection in a record is a value: a {@code @Json} component declared as {@code List}, {@code Set}, {@code Map}
 * or {@code Collection} is read as an unmodifiable collection, and a record replaces it through its builder.
 */
@StormTest(scripts = {"/data.sql", "/json-collections.sql"})
public class JsonCollectionReplacementTest {

    private DataSource dataSource;

    @BeforeEach
    void bindDataSource(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    @Test
    public void aChangeInPlaceOfACollectionThatWasReadThrows() {
        var account = of(dataSource).entity(Account.class).getById(1);
        assertThrows(UnsupportedOperationException.class, () -> account.tags().add("vip"));
        assertThrows(UnsupportedOperationException.class, () -> account.labels().add("z"));
        assertThrows(UnsupportedOperationException.class, () -> account.settings().put("theme", "light"));
        assertThrows(UnsupportedOperationException.class, () -> account.aliases().add("a"));
    }

    @Test
    public void aCollectionIsReplacedThroughTheBuilder() {
        var accounts = of(dataSource).entity(Account.class);
        var account = accounts.getById(1);
        var tags = new ArrayList<>(account.tags());
        tags.add("vip");
        accounts.update(Account_.builder(account).tags(tags).build());
        assertEquals(Arrays.asList("b", null, "a", "vip"), accounts.getById(1).tags());
    }

    @Test
    public void aCollectionKeepsTheOrderAndTheNullElementsOfTheJson() {
        var account = of(dataSource).entity(Account.class).getById(1);
        assertEquals(Arrays.asList("b", null, "a"), account.tags());
        assertEquals(List.of("y", "x"), new ArrayList<>(account.labels()));
        assertEquals(List.of("theme", "locale"), new ArrayList<>(account.settings().keySet()));
        assertNull(account.settings().get("locale"));
        assertEquals(List.of("al", "ally"), new ArrayList<>(account.aliases()));
        assertNull(account.notes());
    }

    @Test
    public void aCollectionIsEqualToACollectionWithTheSameElements() {
        var account = of(dataSource).entity(Account.class).getById(2);
        var copy = new Account(2, "Bob", List.of(), Set.of(), Map.of(), List.of(), List.of("first"));
        assertEquals(copy, account);
        assertEquals(account, copy);
        assertEquals(copy.hashCode(), account.hashCode());
        assertThrows(UnsupportedOperationException.class, () -> account.notes().add("second"));
    }

    @DbTable("account")
    public record GuardedAccount(@PK Integer id, String name, @Json List<String> aliases) implements Entity<Integer> {
        public GuardedAccount {
            aliases = List.copyOf(aliases);
        }
    }

    @Test
    public void aRecordThatCopiesItsListKeepsTheListOfItsConstructor() {
        var accounts = of(dataSource).entity(GuardedAccount.class);
        var account = accounts.getById(1);
        assertEquals(List.of("al", "ally"), account.aliases());
        var aliases = new ArrayList<>(account.aliases());
        var replaced = new GuardedAccount(account.id(), account.name(), aliases);
        aliases.add("late");
        assertEquals(List.of("al", "ally"), replaced.aliases());
        assertThrows(UnsupportedOperationException.class, () -> replaced.aliases().add("late"));
    }

    public record Classes(@Json ArrayList<String> list,
                          @Json HashMap<String, String> hashMap,
                          @Json LinkedHashMap<String, String> linkedHashMap) {}

    @Test
    public void aComponentDeclaredAsAClassHoldsAnInstanceOfThatClassThatCanBeChanged() {
        var classes = of(dataSource).query("SELECT '[\"a\"]', '{\"a\":\"1\"}', '{\"b\":\"2\"}'")
                .getSingleResult(Classes.class);
        assertSame(ArrayList.class, classes.list().getClass());
        assertSame(HashMap.class, classes.hashMap().getClass());
        assertSame(LinkedHashMap.class, classes.linkedHashMap().getClass());
        classes.list().add("b");
        classes.hashMap().put("c", "3");
        classes.linkedHashMap().put("c", "3");
        assertEquals(List.of("a", "b"), classes.list());
        assertEquals(Map.of("a", "1", "c", "3"), classes.hashMap());
        assertEquals(Map.of("b", "2", "c", "3"), classes.linkedHashMap());
    }

    public record Profile(String name, List<String> nicknames) {}

    public record Nested(@Json List<List<String>> matrix,
                         @Json Map<String, List<String>> index,
                         @Json Profile profile) {}

    @Test
    public void theCollectionsInsideTheJsonAreLeftAsTheLibraryReadThem() {
        var nested = of(dataSource)
                .query("SELECT '[[\"a\"],[\"b\"]]', '{\"a\":[\"b\"]}', '{\"name\":\"Alice\",\"nicknames\":[\"al\"]}'")
                .getSingleResult(Nested.class);
        assertThrows(UnsupportedOperationException.class, () -> nested.matrix().add(List.of("c")));
        assertThrows(UnsupportedOperationException.class, () -> nested.index().put("c", List.of()));
        nested.matrix().getFirst().add("c");
        nested.index().get("a").add("c");
        nested.profile().nicknames().add("ally");
        assertEquals(List.of(List.of("a", "c"), List.of("b")), nested.matrix());
        assertEquals(Map.of("a", List.of("b", "c")), nested.index());
        assertEquals(new Profile("Alice", List.of("al", "ally")), nested.profile());
    }

    public enum Color { RED, GREEN, BLUE }

    public record Ordered(@Json Set<Integer> set,
                          @Json HashSet<Integer> hashSet,
                          @Json Map<Color, Integer> colors,
                          @Json Map<String, Map<Color, Set<Integer>>> nested) {}

    @Test
    public void setsAndMapsKeepTheOrderOfTheJson() {
        var ordered = of(dataSource)
                .query("SELECT '[30,1,17]', '[30,1,17]', '{\"BLUE\":1,\"RED\":2}', '{\"a\":{\"GREEN\":[30,1,17],\"RED\":[]}}'")
                .getSingleResult(Ordered.class);
        assertEquals(List.of(30, 1, 17), List.copyOf(ordered.set()));
        assertEquals(List.of(30, 1, 17), List.copyOf(ordered.hashSet()));
        assertEquals(List.of(Color.BLUE, Color.RED), List.copyOf(ordered.colors().keySet()));
        assertEquals(List.of(Color.GREEN, Color.RED), List.copyOf(ordered.nested().get("a").keySet()));
        assertEquals(List.of(30, 1, 17), List.copyOf(ordered.nested().get("a").get(Color.GREEN)));
        assertEquals(Map.of(Color.BLUE, 1, Color.RED, 2), ordered.colors());
    }

    /** Reads a set in the reverse of its natural order. */
    public static final class ReverseSetDeserializer extends JsonDeserializer<Set<String>> {
        @Override
        public Set<String> deserialize(JsonParser parser, DeserializationContext context) throws IOException {
            var values = new TreeSet<String>(reverseOrder());
            values.addAll(List.of(parser.readValueAs(String[].class)));
            return values;
        }
    }

    public record Reversed(@Json @JsonDeserialize(using = ReverseSetDeserializer.class) Set<String> values) {}

    @Test
    public void theDeserializerOfASetIsUsed() {
        var reversed = of(dataSource).query("SELECT '[\"a\",\"c\",\"b\"]'").getSingleResult(Reversed.class);
        assertEquals(List.of("c", "b", "a"), List.copyOf(reversed.values()));
    }

    public record Counts(int count, long total, boolean active, String name) {}

    public record WithCounts(@Json Counts counts) {}

    public record WithStrictCounts(@Json(failOnMissing = true) Counts counts) {}

    @Test
    public void aMissingPrimitiveIsItsDefaultUnlessTheFieldRefusesIt() {
        var query = "SELECT '{\"name\":\"a\"}'";
        assertEquals(new Counts(0, 0, false, "a"), of(dataSource).query(query).getSingleResult(WithCounts.class).counts());
        assertThrows(PersistenceException.class, () -> of(dataSource).query(query).getSingleResult(WithStrictCounts.class));
        assertEquals(new Counts(0, 0, false, "a"), of(dataSource)
                .query("SELECT '{\"count\":null,\"total\":null,\"active\":null,\"name\":\"a\"}'")
                .getSingleResult(WithCounts.class).counts());
    }

    @DbTable("account")
    public record AnyAccount(@PK Integer id, String name, @Json Object aliases) implements Entity<Integer> {}

    /** The value of the field is a text and not the JSON of one. */
    @Test
    public void aTextInAFieldOfAWiderTypeIsReadAsItWasWritten() {
        var accounts = of(dataSource).entity(AnyAccount.class);
        for (Object value : List.of("abc", "5", "{", List.of("a", 1), 5)) {
            accounts.update(new AnyAccount(1, "Alice", value));
            assertEquals(value, accounts.getById(1).aliases());
        }
    }
}
