package st.orm.core.template.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;
import st.orm.core.spi.DefaultSqlDialect;

class KeyChunksTest {

    @Test
    void compoundKeysTakeSmallerChunksWhereEveryColumnIsSpelledOut() {
        var expanding = new DefaultSqlDialect();
        var comparingTuples = new DefaultSqlDialect() {
            @Override
            public boolean supportsMultiValueTuples() {
                return true;
            }
        };
        assertEquals(1000, KeyChunks.size(expanding, false));
        assertEquals(100, KeyChunks.size(expanding, true));
        assertEquals(1000, KeyChunks.size(comparingTuples, false));
        assertEquals(1000, KeyChunks.size(comparingTuples, true));
    }
}
