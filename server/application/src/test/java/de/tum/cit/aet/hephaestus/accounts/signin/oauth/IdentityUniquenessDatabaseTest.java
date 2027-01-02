package de.tum.cit.aet.hephaestus.accounts.signin.oauth;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.NativeOrganization;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

@Tag("database")
class IdentityUniquenessDatabaseTest {

    private static final String UNIQUE_INDEX = "uk_identity_provider_key";

    private static final TestDatabase DATABASE =
            PostgreSQLTestContainer.createMigratedDatabase("identity_uniqueness_test");

    static {
        NativeOrganization.seed(DATABASE);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "HTTPS://SERVER.example:443/", "https://server.example:443/path", "http://server.example:80",
                "https://server.example:65536", "https://bad..example", "https://server.example/invalid%2",
                "https://server.example/", "https://[::1]", "https://server.example?x=1"
            })
    void shouldRejectANonCanonicalServerBeforeItCanOwnIdentities(String url) throws Exception {
        try (Connection c = newConnection()) {
            assertThatThrownBy(() -> insertServer(c, "GITLAB", url))
                    .hasMessageContaining("ck_integration_server_address");
        }
    }

    @Test
    void shouldRejectARepeatedProviderKeyWithoutATeam() throws Exception {
        try (Connection c = newConnection()) {
            long provider = insertServer(c, "GITHUB", "https://dup-null-team.example");
            long accountA = insertAccount(c, "A");
            long accountB = insertAccount(c, "B");

            // An empty team ID identifies a provider login without a team.
            assertThatCode(() -> insertIdentity(c, accountA, provider, "race-subject", ""))
                    .doesNotThrowAnyException();

            assertThatThrownBy(() -> insertIdentity(c, accountB, provider, "race-subject", ""))
                    .hasMessageContaining(UNIQUE_INDEX);
        }
    }

    @Test
    void shouldAllowTheSameUserKeyOnDifferentProviders() throws Exception {
        try (Connection c = newConnection()) {
            long github = insertServer(c, "GITHUB", "https://multi-provider-gh.example");
            long gitlab = insertServer(c, "GITLAB", "https://multi-provider-gl.example");
            long account = insertAccount(c, "Multi");

            assertThatCode(() -> {
                        insertIdentity(c, account, github, "shared-subject", "");
                        insertIdentity(c, account, gitlab, "shared-subject", "");
                    })
                    .doesNotThrowAnyException();
        }
    }

    @Test
    void shouldPartitionProviderKeysByTeamAndRejectARepeatedTeam() throws Exception {
        try (Connection c = newConnection()) {
            long provider = insertServer(c, "GITLAB", "https://teams.example.test");
            long a1 = insertAccount(c, "T1");
            long a2 = insertAccount(c, "T2");
            long a3 = insertAccount(c, "T3");

            // Distinct teams partition the provider key.
            assertThatCode(() -> {
                        insertIdentity(c, a1, provider, "team-subject", "team-alpha");
                        insertIdentity(c, a2, provider, "team-subject", "team-beta");
                    })
                    .doesNotThrowAnyException();

            // A repeated provider key within a team must collide.
            assertThatThrownBy(() -> insertIdentity(c, a3, provider, "team-subject", "team-alpha"))
                    .hasMessageContaining(UNIQUE_INDEX);
        }
    }

    private static long insertServer(Connection c, String type, String serverUrl) throws Exception {
        try (PreparedStatement ps =
                c.prepareStatement("INSERT INTO integration_server (type, server_url) VALUES (?, ?) RETURNING id")) {
            ps.setString(1, type);
            ps.setString(2, serverUrl);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getLong(1);
            }
        }
    }

    private static long insertAccount(Connection c, String displayName) throws Exception {
        try (PreparedStatement ps = c.prepareStatement("INSERT INTO account (display_name) VALUES (?) RETURNING id")) {
            ps.setString(1, displayName);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getLong(1);
            }
        }
    }

    private static void insertIdentity(
            Connection c, long accountId, long serverId, String providerUserKey, String providerTeamId)
            throws Exception {
        try (PreparedStatement ps = c.prepareStatement(
                "INSERT INTO identity (account_id, server_id, provider_user_key, provider_team_id, linked_via) VALUES (?, ?, ?, ?, 'SIGN_IN')")) {
            ps.setLong(1, accountId);
            ps.setLong(2, serverId);
            ps.setString(3, providerUserKey);
            ps.setString(4, providerTeamId);
            ps.executeUpdate();
        }
    }

    private static Connection newConnection() throws Exception {
        return DriverManager.getConnection(
                NativeOrganization.jdbcUrl(DATABASE), DATABASE.username(), DATABASE.password());
    }
}
