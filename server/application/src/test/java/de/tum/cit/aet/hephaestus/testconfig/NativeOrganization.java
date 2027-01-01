package de.tum.cit.aet.hephaestus.testconfig;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/** Organization for native database tests that open their own connections outside Spring. */
public final class NativeOrganization {
    private NativeOrganization() {}

    public static void seed(TestDatabase database) {
        new JdbcTemplate(new DriverManagerDataSource(database.jdbcUrl(), database.username(), database.password()))
                .update("INSERT INTO organization(id, name, host) VALUES (978000, 'Native', 'native.example.test')");
    }

    public static String jdbcUrl(TestDatabase database) {
        return database.jdbcUrl() + "?options=-c%20hephaestus.organization_id=978000";
    }

    /** Bind only connections to the finished copy. Template names come from the unmodified URL. */
    public static TestDatabase bind(TestDatabase database) {
        return new TestDatabase(jdbcUrl(database), database.username(), database.password());
    }
}
