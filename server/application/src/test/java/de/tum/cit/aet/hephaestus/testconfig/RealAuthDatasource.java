package de.tum.cit.aet.hephaestus.testconfig;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;

/**
 * Shared {@code @DynamicPropertySource} datasource wiring for integration tests that need the
 * <b>real</b> security chain (genuine ES256 cookie-JWT + {@code RevocationAwareJwtDecoder}) and so
 * cannot extend {@link BaseIntegrationTest} — its {@link TestSecurityConfig} swaps in a mock JWT
 * decoder. Carries the same Postgres + HikariCP settings as {@link BaseIntegrationTest} so these
 * tests get the pool sizing that {@code REQUIRES_NEW} paths (e.g. {@link DatabaseTestUtils}) need,
 * instead of a hand-trimmed copy per test.
 */
public final class RealAuthDatasource {

    // The real issuer has its own host. It cannot share the first organization with localhost.
    private static final TestDatabase DATABASE = PostgreSQLTestContainer.createMigratedDatabase("real_auth");

    private RealAuthDatasource() {}

    public static JdbcTemplate ownerJdbc() {
        return PostgreSQLTestContainer.ownerJdbc(DATABASE);
    }

    static ScopedValue.Carrier fixtures() {
        return PostgreSQLTestContainer.using(DATABASE);
    }

    public static void register(DynamicPropertyRegistry registry) {
        var application = PostgreSQLTestContainer.asApplication(DATABASE);
        var owner = PostgreSQLTestContainer.asOwner(DATABASE);
        registry.add("spring.datasource.url", application::jdbcUrl);
        registry.add("spring.datasource.username", application::username);
        registry.add("spring.datasource.password", application::password);
        registry.add("spring.liquibase.user", owner::username);
        registry.add("spring.liquibase.password", owner::password);
        registry.add("spring.datasource.hikari.maximum-pool-size", () -> "10");
        registry.add("spring.datasource.hikari.minimum-idle", () -> "0");
        registry.add("spring.datasource.hikari.max-lifetime", () -> "300000");
        registry.add("spring.datasource.hikari.connection-timeout", () -> "10000");
        registry.add("spring.datasource.hikari.idle-timeout", () -> "10000");
        registry.add("spring.datasource.hikari.leak-detection-threshold", () -> "10000");
    }
}
