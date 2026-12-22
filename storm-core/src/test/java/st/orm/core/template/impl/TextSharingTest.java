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
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static st.orm.core.template.impl.TextSharing.MAX_LENGTH;
import static st.orm.core.template.impl.TextSharing.PROBE;
import static st.orm.core.template.impl.TextSharing.WINDOW;

import org.junit.jupiter.api.Test;

/**
 * The values of one text column of one query: a repeated value is one instance, a long value is passed through, and
 * sharing ends for a column that does not repeat.
 */
class TextSharingTest {

    /** The fewest shared values of a window that keep a column shared: one in ten. */
    private static final int MIN_SHARED = WINDOW / 10;

    private final TextSharing sharing = new TextSharing();
    private int unique;

    /** Returns an instance of its own with the given text, as a driver decodes one for every row. */
    private static String read(String text) {
        return new String(text.toCharArray());
    }

    /** Returns whether the column still shares, asked with a value that no other test value equals. */
    private boolean shares() {
        String text = "shares-" + unique++;
        String first = sharing.share(read(text));
        return sharing.share(read(text)) == first;
    }

    /**
     * Reads the given number of values, of which the given number repeats the first one and is shared; every other
     * value is unique.
     */
    private void readValues(int values, int shared) {
        String repeated = "repeated-" + unique++;
        String first = sharing.share(read(repeated));
        for (int i = 0; i < shared; i++) {
            assertSame(first, sharing.share(read(repeated)));
        }
        for (int i = shared + 1; i < values; i++) {
            String value = read("unique-" + unique++);
            assertSame(value, sharing.share(value));
        }
    }

    @Test
    void aRepeatedValueIsOneInstance() {
        String amsterdam = sharing.share(read("Amsterdam"));
        String rotterdam = sharing.share(read("Rotterdam"));
        assertEquals("Amsterdam", amsterdam);
        assertEquals("Rotterdam", rotterdam);
        assertSame(amsterdam, sharing.share(read("Amsterdam")));
        assertSame(rotterdam, sharing.share(read("Rotterdam")));
        assertSame(amsterdam, sharing.share(read("Amsterdam")));
    }

    @Test
    void aValueReadForTheFirstTimeIsHeldAsRead() {
        String value = read("Amsterdam");
        assertSame(value, sharing.share(value));
    }

    @Test
    void nullStaysNull() {
        String first = sharing.share(read("Amsterdam"));
        assertNull(sharing.share(null));
        assertSame(first, sharing.share(read("Amsterdam")));
    }

    @Test
    void aValueOfTheMaximumLengthIsShared() {
        String text = "x".repeat(MAX_LENGTH);
        String first = sharing.share(read(text));
        assertSame(first, sharing.share(read(text)));
    }

    @Test
    void aLongerValueIsPassedThrough() {
        String text = "x".repeat(MAX_LENGTH + 1);
        String first = sharing.share(read(text));
        String second = read(text);
        assertSame(second, sharing.share(second));
        assertNotSame(first, second);
        assertEquals(text, second);
    }

    @Test
    void multiByteTextIsSharedByItsValue() {
        String text = "Zoë from 東京 🙂";
        String first = sharing.share(read(text));
        assertEquals(text, first);
        assertSame(first, sharing.share(read(text)));
        String other = read("Zoë from 東京 🙃");
        assertSame(other, sharing.share(other));
        assertEquals("Zoë from 東京 🙃", other);
    }

    @Test
    void twoValuesOfOneSlotEvictEachOther() {
        // Equal hashes, so one slot.
        assertEquals("Aa".hashCode(), "BB".hashCode());
        String first = sharing.share(read("Aa"));
        String other = read("BB");
        assertSame(other, sharing.share(other));
        String again = read("Aa");
        assertSame(again, sharing.share(again));
        assertNotSame(first, again);
        assertSame(again, sharing.share(read("Aa")));
    }

    @Test
    void aColumnOfUniqueValuesEndsSharingAtTheProbe() {
        readValues(PROBE, 0);
        assertFalse(shares());
    }

    @Test
    void aColumnSharesUntilTheProbe() {
        readValues(PROBE - 2, 0);
        assertTrue(shares());
    }

    @Test
    void aColumnOfLongValuesEndsSharingAtTheProbe() {
        String text = "x".repeat(MAX_LENGTH + 1);
        for (int i = 0; i < PROBE; i++) {
            sharing.share(read(text));
        }
        assertFalse(shares());
    }

    @Test
    void oneSharedValueAtTheProbeKeepsTheColumnShared() {
        readValues(PROBE, 1);
        assertTrue(shares());
    }

    @Test
    void valuesTheDriverSharesAreNotCounted() {
        String value = "Amsterdam";
        for (int i = 0; i < PROBE; i++) {
            assertSame(value, sharing.share(value));
        }
        assertFalse(shares());
    }

    @Test
    void fewerThanOneSharedValueInTenEndsSharingAtTheWindow() {
        readValues(WINDOW, MIN_SHARED - 1);
        assertFalse(shares());
    }

    @Test
    void oneSharedValueInTenKeepsTheColumnShared() {
        readValues(WINDOW, MIN_SHARED);
        assertTrue(shares());
    }

    @Test
    void everyWindowIsCountedOnItsOwn() {
        readValues(WINDOW, WINDOW - 1);
        // The shared values of the window before do not carry over.
        readValues(WINDOW, MIN_SHARED - 1);
        assertFalse(shares());
    }

    @Test
    void theProbeAppliesToEveryWindow() {
        readValues(WINDOW, WINDOW - 1);
        readValues(PROBE, 0);
        assertFalse(shares());
    }
}
