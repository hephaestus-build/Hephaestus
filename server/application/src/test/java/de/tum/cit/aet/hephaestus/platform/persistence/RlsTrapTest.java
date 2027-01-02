package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.privacy.AccountOwnerScope;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.transaction.support.TransactionTemplate;

class RlsTrapTest extends BaseIntegrationTest {
    @Autowired
    private AccountRepository accounts;

    @Test
    void shouldReadAWorkReviewAndRefusePersonRowsOnTheNextUseOfTheSameConnection() throws SQLException {
        long account = Objects.requireNonNull(
                accounts.save(new Account("Scoped export")).getId());
        var fixture = PostgreSQLTestContainer.ownerJdbc();
        UUID review = UUID.randomUUID();
        String slug = "rls-trap-" + review.toString().substring(0, 8);
        long organization = fixtureSql.first().id();
        long workspace = Objects.requireNonNull(fixture.queryForObject("""
                INSERT INTO workspace(organization_id, slug, display_name, account_login, account_type, status)
                VALUES (?, ?, 'RLS trap', ?, 'ORG', 'ACTIVE') RETURNING id
                """, Long.class, organization, slug, slug));
        long server = Objects.requireNonNull(
                fixture.queryForObject("""
                INSERT INTO integration_server(organization_id, type, server_url)
                VALUES (?, 'GITHUB', ?) RETURNING id
                """, Long.class, organization, "https://" + slug + ".example"));
        long item = Objects.requireNonNull(fixture.queryForObject("""
                INSERT INTO item(workspace_id, kind, server_id, source_tool, native_id)
                VALUES (?, 'github.pull_request', ?, 'GITHUB', '1') RETURNING id
                """, Long.class, workspace, server));
        fixture.update("""
                INSERT INTO review(id, workspace_id, item_id, item_kind, kind, item_version, origin, status, ordered_at, version_kind, audience)
                VALUES (?, ?, ?, 'github.pull_request', 'ITEM', 'v1', 'REQUEST', 'QUEUED', now(), 'ITEM_REVISION', 'PERSONAL')
                """, review, workspace, item);
        var app = PostgreSQLTestContainer.application();
        try (var connection = DriverManager.getConnection(app.jdbcUrl(), app.username(), app.password())) {
            var dataSource = new SingleConnectionDataSource(connection, true);
            var jdbc = new JdbcTemplate(dataSource);
            jdbc.queryForObject(
                    "SELECT set_config('hephaestus.organization_id', ?::text, false)", String.class, organization);
            var owners = new AccountOwnerScope(jdbc);
            var transaction = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
            long export = Objects.requireNonNull(transaction.execute(status -> {
                owners.ofJob(account);
                long id = Objects.requireNonNull(jdbc.queryForObject(
                        "INSERT INTO account_export(account_id) VALUES (?) RETURNING id", Long.class, account));
                assertThat(jdbc.queryForList("SELECT id FROM account_export WHERE id = ?", Long.class, id))
                        .containsExactly(id);
                return id;
            }));

            transaction.executeWithoutResult(status -> {
                assertThat(jdbc.queryForObject("SELECT public.current_owner_account()", Long.class))
                        .isNull();
                owners.ofWorkspaceJob(workspace);
                assertThat(jdbc.queryForList(
                                "SELECT id FROM review WHERE workspace_id = ? AND id = ?",
                                UUID.class,
                                workspace,
                                review))
                        .containsExactly(review);
            });
            assertThatThrownBy(() -> transaction.executeWithoutResult(status ->
                            jdbc.queryForList("SELECT id FROM account_export WHERE id = ?", Long.class, export)))
                    .rootCause()
                    .hasMessageContaining("no account is bound");
        }
    }
}
