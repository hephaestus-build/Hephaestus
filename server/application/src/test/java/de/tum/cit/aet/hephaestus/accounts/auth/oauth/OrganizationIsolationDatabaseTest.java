package de.tum.cit.aet.hephaestus.accounts.auth.oauth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.sql.SQLException;
import java.util.Objects;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

@Tag("database")
class OrganizationIsolationDatabaseTest {
    private final JdbcTemplate owner =
            PostgreSQLTestContainer.ownerJdbc(PostgreSQLTestContainer.createMigratedDatabase("organization_isolation"));

    @Test
    void shouldKeepTheSamePersonAndProjectSeparateOnTwoHosts() {
        var a = organization("one.example.test");
        var b = organization("two.example.test");
        assertThat(a.account()).isNotEqualTo(b.account());
        assertThat(a.workspace()).isNotEqualTo(b.workspace());
        assertThat(a.server()).isNotEqualTo(b.server());

        // Use the schema owner so row policies cannot hide a missing foreign key.
        refuse("UPDATE membership SET account_id = ? WHERE workspace_id = ?", b.account(), a.workspace());
        refuse("UPDATE membership SET workspace_id = ? WHERE account_id = ?", b.workspace(), a.account());
        refuse("UPDATE identity SET provider_id = ? WHERE account_id = ?", b.server(), a.account());
        refuse("UPDATE identity SET account_id = ? WHERE provider_id = ?", b.account(), a.server());
        refuse("UPDATE membership SET organization_id = ? WHERE account_id = ?", b.id(), a.account());
        refuse("UPDATE identity SET organization_id = ? WHERE account_id = ?", b.id(), a.account());
    }

    private void refuse(String sql, long foreign, long local) {
        assertThatThrownBy(() -> owner.update(sql, foreign, local))
                .isInstanceOf(DataIntegrityViolationException.class)
                .rootCause()
                .isInstanceOfSatisfying(
                        SQLException.class,
                        error -> assertThat(error.getSQLState()).isEqualTo("23503"));
    }

    private Customer organization(String host) {
        long id = insert("INSERT INTO organization(name, host) VALUES ('Course', ?) RETURNING id", host);
        long account = insert("""
                INSERT INTO account(organization_id, display_name, primary_email, primary_email_verified_at)
                VALUES (?, 'Sam', 'sam@example.test', now()) RETURNING id
                """, id);
        long workspace = insert("""
                INSERT INTO workspace(organization_id, display_name, slug, status, created_at)
                VALUES (?, 'Project', 'project', 'ACTIVE', now()) RETURNING id
                """, id);
        long server = insert("""
                INSERT INTO integration_server(organization_id, type, server_url, created_at)
                VALUES (?, 'GITHUB', 'https://github.com', now()) RETURNING id
                """, id);
        owner.update("""
                INSERT INTO membership(organization_id, workspace_id, account_id, joined_at)
                VALUES (?, ?, ?, now())
                """, id, workspace, account);
        owner.update("""
                INSERT INTO identity(organization_id, account_id, provider_id, provider_user_key, linked_via, linked_at)
                VALUES (?, ?, ?, '321', 'SIGN_IN', now())
                """, id, account, server);
        return new Customer(id, account, workspace, server);
    }

    private long insert(String statement, Object value) {
        return Objects.requireNonNull(owner.queryForObject(statement, Long.class, value));
    }

    private record Customer(long id, long account, long workspace, long server) {}
}
