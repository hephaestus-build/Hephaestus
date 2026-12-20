package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import java.util.List;
import java.util.UUID;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/** Existing accounts keep their addresses, and only a verified address stays unique. */
@Tag("database")
class AccountVerifiedEmailMigrationTest {
    private static final String CHANGELOG = "-fix-gitlab-verified-email.xml";
    private static final String CONTEXT = "prod";

    private static final String INDEXES = """
            SELECT indexdef FROM pg_indexes
            WHERE schemaname = 'public' AND tablename = 'account' AND indexdef LIKE '%(primary_email)%' ORDER BY 1
            """;

    private static final String ROWS = """
            SELECT concat_ws(' ', id, primary_email, primary_email_verified_at IS NOT NULL, status) FROM account
            WHERE id BETWEEN 979801 AND 979899 ORDER BY id
            """;

    private TestDatabase owner;

    @BeforeEach
    void existingAccounts() throws Exception {
        String name = "account_verified_email_" + UUID.randomUUID().toString().replace("-", "");
        var database = PostgreSQLTestContainer.createDatabase(name);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        owner = PostgreSQLTestContainer.asOwner(database);
        PracticeMigrationFixture.upgradeBefore(owner, CONTEXT, CHANGELOG);
        account(979801, "'verified@example.test'", "now()");
        account(979802, "'unverified@example.test'", "NULL");
        account(979803, "NULL", "NULL");
        account(979804, "NULL", "NULL");
        account(979805, "'deleting@example.test'", "now()");
        PracticeMigrationFixture.execute(
                owner, "UPDATE account SET status = 'DELETING', deleted_at = now() WHERE id = 979805");
    }

    @Test
    void shouldReserveOnlyVerifiedAddressesAndKeepTheExistingRows() throws Exception {
        List<@Nullable String> before = PracticeMigrationFixture.column(owner, ROWS);

        upgrade();

        assertThat(PracticeMigrationFixture.column(owner, ROWS)).hasSize(5).containsExactlyElementsOf(before);
        account(979811, "'Verified@example.test'", "NULL");
        account(979812, "'unverified@example.test'", "NULL");
        account(979813, "'Unverified@example.test'", "now()");
        account(979814, "'deleting@example.test'", "now()");
        assertThatThrownBy(() -> account(979815, "'VERIFIED@example.test'", "now()"))
                .hasStackTraceContaining("uq_account_verified_email_active");
    }

    @Test
    void shouldRollBackOnlyWhileNoTwoAccountsHaveTheSameAddress() throws Exception {
        List<@Nullable String> before = PracticeMigrationFixture.column(owner, INDEXES);
        upgrade();
        List<@Nullable String> after = PracticeMigrationFixture.column(owner, INDEXES);
        assertThat(after).isNotEqualTo(before);
        account(979811, "'Verified@example.test'", "NULL");

        assertThatThrownBy(this::rollback)
                .hasStackTraceContaining("Restore a verified backup instead")
                .hasStackTraceContaining("To find them: SELECT primary_email, array_agg(id)");
        assertThat(PracticeMigrationFixture.column(owner, INDEXES)).containsExactlyElementsOf(after);

        PracticeMigrationFixture.execute(owner, "DELETE FROM account WHERE id = 979811");
        rollback();
        assertThat(PracticeMigrationFixture.column(owner, INDEXES)).containsExactlyElementsOf(before);
        upgrade();
        assertThat(PracticeMigrationFixture.column(owner, INDEXES)).containsExactlyElementsOf(after);
    }

    private void account(long id, String email, String verifiedAt) {
        PracticeMigrationFixture.execute(owner, """
                INSERT INTO account(id, display_name, primary_email, primary_email_verified_at)
                OVERRIDING SYSTEM VALUE VALUES (%d, 'Person', %s, %s)
                """.formatted(id, email, verifiedAt));
    }

    private void upgrade() throws Exception {
        liquibase(liquibase -> PracticeMigrationFixture.upgradeOnly(liquibase, CONTEXT, CHANGELOG));
    }

    private void rollback() throws Exception {
        liquibase(liquibase -> PracticeMigrationFixture.rollbackOnly(liquibase, CONTEXT, CHANGELOG));
    }

    private interface LiquibaseStep {
        void run(Liquibase liquibase) throws Exception;
    }

    private void liquibase(LiquibaseStep step) throws Exception {
        var source = new DriverManagerDataSource(owner.jdbcUrl(), owner.username(), owner.password());
        try (var connection = source.getConnection();
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            step.run(liquibase);
        }
    }
}
