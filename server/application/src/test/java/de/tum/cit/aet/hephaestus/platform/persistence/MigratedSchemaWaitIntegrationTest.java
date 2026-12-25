package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.zaxxer.hikari.HikariDataSource;
import de.tum.cit.aet.hephaestus.Application;
import de.tum.cit.aet.hephaestus.reviews.handler.AgentHandlerTestDoubles;
import de.tum.cit.aet.hephaestus.testconfig.IsolatedTests;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import de.tum.cit.aet.hephaestus.testconfig.SharedEventRecorder;
import de.tum.cit.aet.hephaestus.testconfig.SharedTestDoubles;
import de.tum.cit.aet.hephaestus.testconfig.StubInstallationRepositoryListing;
import de.tum.cit.aet.hephaestus.testconfig.TestAsyncConfiguration;
import de.tum.cit.aet.hephaestus.testconfig.TestSecurityConfig;
import java.time.Duration;
import java.util.List;
import javax.sql.DataSource;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.liquibase.autoconfigure.LiquibaseProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.io.DefaultResourceLoader;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/**
 * What a process that does not migrate waits for. One test starts the application the way every role starts in
 * production, with Liquibase off: the wait ends before Hibernate reads the schema. The others ask the wait itself. Each
 * waits for the starting schema, whose file never goes, and {@code ScrapeContractIntegrationTest} starts on the whole
 * changelog.
 */
@Tag("integration")
@ResourceLock(providers = IsolatedTests.class)
class MigratedSchemaWaitIntegrationTest {

    private static final String CHANGELOG = "classpath:db/changelog/1.0.0/baseline.xml";

    @Test
    void shouldStartWithoutMigratingWhenTheSchemaIsCurrent() {
        var database = PostgreSQLTestContainer.createApplicationDatabase("hephaestus_wait_current");
        var jdbc = jdbc(database);
        String history = "SELECT count(*) FROM databasechangelog";
        Long before = jdbc.queryForObject(history, Long.class);

        assertThatCode(() -> waitFor(database)).doesNotThrowAnyException();

        assertThat(jdbc.queryForObject(history, Long.class)).isEqualTo(before);
    }

    @Test
    void shouldStopBeforeServingWhenOnlyTheSweepKeyIsMissing() {
        var database = PostgreSQLTestContainer.createApplicationDatabase("hephaestus_wait_sweep_key");
        assertThat(jdbc(database).update("DELETE FROM system_secret WHERE name = ?", RowSweepAdmissionKey.NAME))
                .isEqualTo(1);

        assertThatThrownBy(() -> waitFor(database))
                .hasMessageContaining("has not installed the owner sweep admission key");
    }

    @Test
    void shouldRefuseToStartAsTheSchemaOwnerOrSuperuser() {
        var database = PostgreSQLTestContainer.createApplicationDatabase("hephaestus_wait_privileged");
        for (var privileged : new TestDatabase[] {
            PostgreSQLTestContainer.asOwner(database),
            new TestDatabase(
                    database.jdbcUrl(),
                    PostgreSQLTestContainer.administrator().username(),
                    PostgreSQLTestContainer.administrator().password())
        }) {
            new ApplicationContextRunner()
                    .withBean(JdbcTemplate.class, () -> jdbc(privileged))
                    .withUserConfiguration(DatabaseRoleGuard.class)
                    .run(application -> assertThat(application)
                            .getFailure()
                            .rootCause()
                            .hasMessageContaining("must use the restricted hephaestus_app role"));
        }
    }

    @Test
    void shouldStopBeforeTheSchemaIsUsedWhenTheMigrationHasNotRun() {
        TestDatabase database = PostgreSQLTestContainer.createDatabase("hephaestus_wait_unmigrated");

        // Without the ordering, Hibernate's schema validation would fail first, naming a missing table.
        assertThatThrownBy(() -> start(database).close())
                .rootCause()
                .hasMessageContaining("The database schema is behind this release");
    }

    @Test
    void shouldWaitForADatabaseThatDoesNotAcceptAConnectionYet() {
        // Port 1 refuses at once, as PostgreSQL does while it starts beside the server of a first install.
        // Without a pool, which would first wait a second of its own. The missing role below is refused through one.
        var unreachable =
                new DriverManagerDataSource("jdbc:postgresql://127.0.0.1:1/hephaestus", "hephaestus", "unused");

        assertThatThrownBy(() -> waitFor(unreachable))
                .hasStackTraceContaining("The database refused a connection")
                .hasStackTraceContaining("The wait ended after PT0.1S");
    }

    @Test
    void shouldWaitForARoleThatTheMigrationHasNotCreatedYet() {
        // The migration Job creates the server's role, so until it runs PostgreSQL answers 28P01, for any database.
        var withoutRole = new TestDatabase(
                PostgreSQLTestContainer.administrator().jdbcUrl(), "hephaestus_role_not_created", "unused");

        assertThatThrownBy(() -> waitFor(withoutRole))
                .hasStackTraceContaining("The database refused a connection")
                .hasStackTraceContaining("Check the database address and credentials")
                .rootCause()
                .hasMessageContaining("hephaestus_role_not_created");
    }

    /** The wait of a process with this pool, as Spring runs it when it creates the bean. */
    private static void waitFor(TestDatabase database) throws Exception {
        try (var pool = new HikariDataSource()) {
            pool.setJdbcUrl(database.jdbcUrl());
            pool.setUsername(database.username());
            pool.setPassword(database.password());
            pool.setMaximumPoolSize(1);
            waitFor(pool);
        }
    }

    private static void waitFor(DataSource database) throws Exception {
        var changelog = new LiquibaseProperties();
        changelog.setChangeLog(CHANGELOG);
        changelog.setContexts(List.of("dev"));
        new MigratedSchemaWait(database, changelog, new DefaultResourceLoader(), Duration.ofMillis(100), "test")
                .afterPropertiesSet();
    }

    private static JdbcTemplate jdbc(TestDatabase database) {
        return new JdbcTemplate(
                new DriverManagerDataSource(database.jdbcUrl(), database.username(), database.password()));
    }

    private static ConfigurableApplicationContext start(TestDatabase database) {
        var application = new SpringApplication(
                Application.class,
                TestSecurityConfig.class,
                TestAsyncConfiguration.class,
                SharedEventRecorder.class,
                StubInstallationRepositoryListing.class,
                SharedTestDoubles.class,
                AgentHandlerTestDoubles.class);
        application.setAdditionalProfiles("test");
        return application.run(
                "--spring.datasource.url=" + database.jdbcUrl(),
                "--spring.datasource.username=" + database.username(),
                "--spring.datasource.password=" + database.password(),
                "--spring.datasource.hikari.maximum-pool-size=4",
                "--spring.liquibase.enabled=false",
                "--spring.liquibase.change-log=" + CHANGELOG,
                // Nothing migrates this database, so a longer wait ends in the same way.
                "--hephaestus.database.migration-wait=100ms",
                "--server.port=0",
                "--management.server.port=0",
                "--hephaestus.llm.display-currency=",
                "--spring.main.banner-mode=off");
    }
}
