package st.orm.jackson.model;


/**
 * Simple business object representing an address.
 */
public record Address(
        String address,
        String city
) {}
