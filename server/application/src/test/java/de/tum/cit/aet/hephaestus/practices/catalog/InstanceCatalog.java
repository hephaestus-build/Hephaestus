package de.tum.cit.aet.hephaestus.practices.catalog;

import org.springframework.jdbc.core.JdbcTemplate;

/** The one practice catalog of the instance, for the tests that change it and the tests that read it. */
public final class InstanceCatalog {

    /** The lock of the catalog: a test that changes it takes it alone, a test that reads it more than once shares it. */
    public static final String LOCK = "the practice catalog of the instance";

    private InstanceCatalog() {}

    /** Takes back every change, so the next test finds the catalog as Hephaestus ships it. */
    public static void reset(JdbcTemplate jdbc) {
        jdbc.update("DELETE FROM catalog_entry");
    }
}
