package de.tum.cit.aet.hephaestus.testconfig;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import de.tum.cit.aet.hephaestus.platform.tenancy.TenancyViolationException;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@UnboundEntryPoint
class FixtureSqlIntegrationTest extends RealAuthIntegrationTest {
    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate rows;

    @Autowired
    @FixtureSql.Rows
    private NamedParameterJdbcTemplate named;

    @Autowired
    @FixtureSql.Rows
    private JdbcClient client;

    @Test
    void scopedStatementsDoNotChangeTheApplicationClientOrTheCaller() {
        assertUnbound();
        var id = fixtureSql.first().id();
        String statement = "SELECT current_organization()";
        assertThat(rows.queryForObject(statement, Long.class)).isEqualTo(id);
        assertUnbound();
        assertThat(named.queryForObject(statement, Map.of(), Long.class)).isEqualTo(id);
        assertUnbound();
        assertThat(client.sql(statement).query(Long.class).single()).isEqualTo(id);
        assertUnbound();
    }

    @Test
    void onlyFixtureStatementsSeeTheChosenHostAndARejectedWriteRollsBack() {
        assertUnbound();
        var first = fixtureSql.first();
        var chosen = fixtureSql.read(sql -> {
            assertThat(OrganizationContext.current()).contains(first);
            assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                    .isTrue();
            return Objects.requireNonNull(sql.queryForObject("SELECT current_organization()", Long.class));
        });
        assertThat(chosen).isEqualTo(first.id());
        assertUnbound();
        assertThatThrownBy(() -> fixtureSql.write(sql -> {
                    sql.update("INSERT INTO account (display_name) VALUES ('Rollback')");
                    throw new IllegalStateException("reject");
                }))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("reject");
        assertUnbound();
        long count = fixtureSql.read(
                sql -> Objects.requireNonNull(sql.queryForObject("SELECT count(*) FROM account", Long.class)));
        assertThat(count).isZero();
        RestoreRows.turnOff(fixtureSql);
        assertThat(RestoreRows.isOn(fixtureSql)).isFalse();
        assertUnbound();
    }

    @Test
    void onlyTheTextOfAFixtureStatementSkipsTheWorkspaceInspector() {
        String acrossWorkspaces = "SELECT count(*) FROM agent_action WHERE state = 'QUEUED'";
        ThrowingCallable application = () -> jdbc.queryForObject(acrossWorkspaces, Long.class);

        assertThat(rows.queryForObject(acrossWorkspaces, Long.class)).isZero();
        assertThat(client.sql(acrossWorkspaces).query(Long.class).single()).isZero();
        var built = new JdbcTemplate(Objects.requireNonNull(rows.getDataSource()));
        assertThatThrownBy(() -> built.queryForObject(acrossWorkspaces, Long.class))
                .isInstanceOf(TenancyViolationException.class);
        fixtureSql.write(sql -> {
            assertThat(sql.queryForObject(acrossWorkspaces, Long.class)).isZero();
            assertThatThrownBy(application).isInstanceOf(TenancyViolationException.class);
            sql.query(acrossWorkspaces, row -> {
                assertThatThrownBy(application).isInstanceOf(TenancyViolationException.class);
            });
        });
    }

    @Test
    void rowPoliciesApplyToAFixtureStatement() {
        String accounts = "SELECT count(*) FROM account";
        fixtureSql.write(sql -> sql.update("INSERT INTO account (display_name) VALUES ('In the first organization')"));
        assertThat(rows.queryForObject(accounts, Long.class)).isOne();
        var other = new OrganizationContext(fixtureSql.first().id() + 1_000_000, "other.example.com", false);
        Long seen = other.bind().call(() -> fixtureSql.read(sql -> sql.queryForObject(accounts, Long.class)));
        assertThat(seen).isZero();
    }

    @Test
    void aDirectCallHasACallerAndAScheduledMethodBindsItsOwnOrganization() {
        var service = fixtureSql.asCaller(new Service());

        assertThat(service.direct()).contains(fixtureSql.first());
        assertThat(service.scheduled()).isEmpty();
        assertUnbound();
    }

    static class Service {
        Optional<OrganizationContext> direct() {
            return OrganizationContext.current();
        }

        @Scheduled(fixedDelay = 1)
        Optional<OrganizationContext> scheduled() {
            return OrganizationContext.current();
        }
    }

    private void assertUnbound() {
        assertThat(OrganizationContext.current()).isEmpty();
        assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                .isFalse();
        assertThat(jdbc.queryForObject("SELECT current_organization()", Long.class))
                .isNull();
    }
}
