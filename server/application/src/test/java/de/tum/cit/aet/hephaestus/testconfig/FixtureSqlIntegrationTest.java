package de.tum.cit.aet.hephaestus.testconfig;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import java.util.Map;
import java.util.Objects;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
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
        SilentModeRows.turnOff(fixtureSql);
        assertThat(SilentModeRows.isOn(fixtureSql)).isFalse();
        assertUnbound();
    }

    private void assertUnbound() {
        assertThat(OrganizationContext.current()).isEmpty();
        assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                .isFalse();
        assertThat(jdbc.queryForObject("SELECT current_organization()", Long.class))
                .isNull();
    }
}
