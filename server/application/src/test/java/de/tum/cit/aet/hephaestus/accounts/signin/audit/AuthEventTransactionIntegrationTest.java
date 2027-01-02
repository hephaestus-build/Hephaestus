package de.tum.cit.aet.hephaestus.accounts.signin.audit;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.platform.audit.auth.AuthEvent;
import de.tum.cit.aet.hephaestus.platform.audit.auth.AuthEventLogger;
import de.tum.cit.aet.hephaestus.platform.web.TimeIdCursor;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.QueryPlans;
import de.tum.cit.aet.hephaestus.testconfig.SqlStatementCounter;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

class AuthEventTransactionIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private AuthEventLogger logger;

    @Autowired
    private AuthEventRepository events;

    @Autowired
    private PlatformTransactionManager transactions;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Test
    void shouldStartTheIndexAtTheCursorWhenAPageIsRead(
            @Autowired SqlStatementCounter statements, @Autowired QueryPlans plans) {
        var start = TimeIdCursor.newestFirst(null);
        var page = statements.measure(() ->
                events.findForAdmin(null, null, null, null, null, null, start.at(), start.id(), PageRequest.of(0, 50)));

        // The driver sends the type of a parameter that is only compared with NULL. A plan without values needs it
        // here.
        var typed = page.sql().stream()
                .map(sql -> sql.replaceAll("(?i)\\? is null", "CAST(? AS text) IS NULL"))
                .toList();
        // The index holds the time alone. Only the comparison of time and id together gives "at or before" the cursor.
        assertThat(plans.indexScans(typed)).anyMatch(scan -> scan.condition().contains("occurred_at <= "));
    }

    @Test
    void shouldCommitOneAuditWithItsOwningTransaction() {
        String details = details();

        new TransactionTemplate(transactions)
                .executeWithoutResult(status ->
                        assertThat(event(details).recordInCurrentTransaction()).isTrue());

        assertThat(count(details)).isOne();
    }

    @Test
    void shouldRollBackAuditWhenItsOwningTransactionRollsBack() {
        String details = details();

        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            assertThat(event(details).recordInCurrentTransaction()).isTrue();
            events.flush();
            assertThat(count(details)).isOne();
            status.setRollbackOnly();
        });

        assertThat(count(details)).isZero();
    }

    @Test
    void shouldKeepExistingIndependentAuditWhenTheCallerRollsBack() {
        String details = details();

        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            assertThat(event(details).record()).isTrue();
            status.setRollbackOnly();
        });

        assertThat(count(details)).isOne();
    }

    @Test
    void shouldRefuseJoinedAuditWithoutAnOwningTransaction() {
        String details = details();

        assertThat(event(details).recordInCurrentTransaction()).isFalse();

        assertThat(count(details)).isZero();
    }

    private AuthEventLogger.Draft event(String details) {
        return logger.event(AuthEvent.EventType.ACCOUNT_STATUS_CHANGED, AuthEvent.Result.SUCCESS)
                .details(details);
    }

    private long count(String details) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM auth_event WHERE event_type='ACCOUNT_STATUS_CHANGED' AND details=?",
                Long.class,
                details));
    }

    private static String details() {
        return "{\"requestId\":\"" + UUID.randomUUID() + "\"}";
    }
}
