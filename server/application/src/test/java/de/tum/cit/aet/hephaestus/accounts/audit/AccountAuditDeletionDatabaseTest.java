package de.tum.cit.aet.hephaestus.accounts.audit;

import static de.tum.cit.aet.hephaestus.platform.persistence.PracticeDatabase.dataSource;
import static de.tum.cit.aet.hephaestus.platform.persistence.PracticeDatabase.execute;
import static de.tum.cit.aet.hephaestus.platform.persistence.PracticeDatabase.withHistory;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.NativeOrganization;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.sql.SQLException;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Tag("database")
class AccountAuditDeletionDatabaseTest {
    private static final String RECORD = """
        INSERT INTO config_audit_event(id,workspace_id,actor_kind,actor_account_id,acting_account_id,
            entity_type,entity_id,action,changed_keys)
        VALUES(995961,995960,'IMPERSONATED',995962,995963,'WORKSPACE_ROLE','995964','UPDATED',ARRAY['role'])
        """;

    @Test
    void shouldClearOnlyTheDeletedAccountFromTheHistoryAndRequest() throws Exception {
        var jdbc = accounts();
        jdbc.update(RECORD);
        jdbc.update("""
            INSERT INTO person_data_request(id,administrator_account_id,state,version,created_at,expires_at,
                counts_json,completed_json)
            VALUES('a061b55b-7f03-4216-bdaa-000000995962',995962,'PREVIEW',0,now(),now()+interval '1 hour','{}','{}')
            """);

        assertThat(jdbc.update("DELETE FROM account WHERE id=995962")).isOne();
        assertThat(jdbc.queryForObject("""
                SELECT actor_account_id IS NULL AND acting_account_id=995963
                FROM config_audit_event WHERE id=995961
                """, Boolean.class)).isTrue();
        assertThat(jdbc.queryForObject("""
                SELECT administrator_account_id IS NULL FROM person_data_request WHERE id='a061b55b-7f03-4216-bdaa-000000995962'
                """, Boolean.class)).isTrue();
        assertThat(jdbc.update("DELETE FROM account WHERE id=995963")).isOne();
        assertThat(jdbc.queryForObject("""
                SELECT actor_account_id IS NULL AND acting_account_id IS NULL
                FROM config_audit_event WHERE id=995961
                """, Boolean.class)).isTrue();
    }

    @Test
    void shouldRefuseAConcurrentChangeByAnAccountThatWasDeleted() throws Exception {
        var jdbc = accounts();
        var transactions =
                new TransactionTemplate(new DataSourceTransactionManager(Objects.requireNonNull(jdbc.getDataSource())));
        var deletion = HeldTransaction.holdIn(
                transactions,
                jdbc,
                () -> assertThat(jdbc.update("DELETE FROM account WHERE id=995962"))
                        .isOne());
        var recording = CompletableFuture.runAsync(() -> jdbc.update(RECORD));
        deletion.commitAfter(recording, () -> assertThat(recording).isNotDone());

        assertThatThrownBy(() -> recording.get(30, TimeUnit.SECONDS))
                .rootCause()
                .isInstanceOfSatisfying(
                        SQLException.class,
                        error -> assertThat(error.getSQLState()).isEqualTo("23503"));
        assertThat(jdbc.queryForList("SELECT id FROM config_audit_event WHERE id=995961", Long.class))
                .isEmpty();
    }

    private static JdbcTemplate accounts() throws Exception {
        var database = withHistory("prod");
        execute(database, """
            INSERT INTO workspace(id,slug,display_name,account_login,account_type,status)
            VALUES(995960,'w995960','Project','w995960','ORG','ACTIVE');
            INSERT INTO account(id,display_name) VALUES(995962,'Admin'),(995963,'Operator');
            """);
        return new JdbcTemplate(
                dataSource(NativeOrganization.inWorkspace(PostgreSQLTestContainer.asApplication(database), 995960)));
    }
}
