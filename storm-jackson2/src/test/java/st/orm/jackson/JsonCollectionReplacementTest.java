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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static st.orm.core.template.ORMTemplate.of;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import st.orm.DbTable;
import st.orm.Entity;
import st.orm.Json;
import st.orm.PK;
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
}
