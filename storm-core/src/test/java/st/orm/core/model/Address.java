package st.orm.core.model;

import org.jspecify.annotations.Nullable;
import st.orm.FK;

/**
 * Simple business object representing an address.
 */
public record Address(
        String address,
        @Nullable @FK City city
) {}
