package de.tum.cit.aet.hephaestus.notifications.subscriptions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.testconfig.NativeOrganization;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.sql.DriverManager;
import java.sql.SQLException;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("database")
class NotificationSubscriptionDatabaseTest {
    @Test
    void shouldRequireTheOwnerExceptForOneIdempotentOptOut() throws SQLException {
        var database = PostgreSQLTestContainer.createMigratedDatabase("subscription_owner");
        NativeOrganization.seed(database);
        var app = PostgreSQLTestContainer.asApplication(database);
        try (var connection =
                        DriverManager.getConnection(NativeOrganization.jdbcUrl(app), app.username(), app.password());
                var statement = connection.createStatement()) {
            statement.execute("""
                    INSERT INTO account(id, display_name, status)
                    VALUES (11, 'First', 'ACTIVE'), (12, 'Second', 'ACTIVE')
                    """);
            try (var insert = connection.prepareStatement("""
                    INSERT INTO notification_subscription
                        (id, account_id, kind, enabled, decided_at, unsubscribe_token_hash, version)
                    VALUES (gen_random_uuid(), ?, 'WORKSPACE_ALERTS', true, now(), ?, 0)
                    """)) {
                insert.setLong(1, 12);
                insert.setString(2, CanonicalDigest.sha256Hex("second"));
                statement.execute("SET hephaestus.owner_account = '11'");
                assertThatThrownBy(insert::executeUpdate)
                        .isInstanceOfSatisfying(
                                SQLException.class,
                                error -> assertThat(error.getSQLState()).isEqualTo("42501"));
                statement.execute("SET hephaestus.owner_account = '12'");
                assertThat(insert.executeUpdate()).isOne();
                statement.execute("SET hephaestus.owner_account = '11'");
                insert.setLong(1, 11);
                insert.setString(2, CanonicalDigest.sha256Hex("first"));
                assertThat(insert.executeUpdate()).isOne();
            }
            try (var rows = statement.executeQuery("SELECT account_id FROM notification_subscription")) {
                assertThat(rows.next()).isTrue();
                assertThat(rows.getLong(1)).isEqualTo(11);
                assertThat(rows.next()).isFalse();
            }
            assertThat(statement.executeUpdate(
                            "UPDATE notification_subscription SET enabled=false WHERE account_id=12"))
                    .isZero();
            assertThat(statement.executeUpdate("DELETE FROM notification_subscription WHERE account_id=12"))
                    .isZero();
            statement.execute("RESET hephaestus.owner_account");
            assertThatThrownBy(() -> statement.executeQuery("SELECT account_id FROM notification_subscription"))
                    .hasMessageContaining("no account is bound");
            statement.execute("SELECT public.unsubscribe_email('wrong')");
            statement.execute("SELECT public.unsubscribe_email('second')");
            statement.execute("SELECT public.unsubscribe_email('second')");
            statement.execute("SET hephaestus.owner_account = '12'");
            try (var rows = statement.executeQuery("SELECT enabled, version FROM notification_subscription")) {
                assertThat(rows.next()).isTrue();
                assertThat(rows.getBoolean(1)).isFalse();
                assertThat(rows.getLong(2)).isOne();
            }
            statement.execute("SET hephaestus.owner_account = '11'");
            try (var rows = statement.executeQuery("SELECT enabled, version FROM notification_subscription")) {
                assertThat(rows.next()).isTrue();
                assertThat(rows.getBoolean(1)).isTrue();
                assertThat(rows.getLong(2)).isZero();
            }
        }
    }
}
