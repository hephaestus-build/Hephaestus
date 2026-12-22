package de.tum.cit.aet.hephaestus.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.events.IntegrationAttentionChangedEvent.Problem;
import de.tum.cit.aet.hephaestus.connections.spi.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.connections.spi.IntegrationState;
import de.tum.cit.aet.hephaestus.platform.security.EncryptionException;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import java.time.Instant;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ConnectionTest extends BaseUnitTest {

    private static final String OLD_KEY = "0123456789abcdef0123456789abcdef";
    private static final String NEW_KEY = "ABCDEFabcdef0123ABCDEFabcdef0123";
    private static final BearerToken TOKEN = new BearerToken("glpat-rotate-me", null);

    @Test
    void shouldClearQuarantineWhenCredentialsAreReplaced() {
        CredentialBundleConverter oldConverter = new CredentialBundleConverter(OLD_KEY);
        CredentialBundleConverter rotatingConverter = new CredentialBundleConverter(NEW_KEY, 2, OLD_KEY, 1);
        Connection connection = connection();
        connection.setCredentials(TOKEN, oldConverter);
        connection.markCredentialRotationFailed(Instant.parse("2026-09-03T12:00:00Z"));

        connection.setCredentials(TOKEN, rotatingConverter);

        assertThat(connection.getCredentialsRotationFailedAt()).isNull();
        assertThat(connection.getCredentialsKeyVersion()).isEqualTo(2);
    }

    @Test
    void shouldReportStoredCredentialsWithoutAKeyThatReadsThem() {
        Connection connection = connection();
        assertThat(connection.hasCredentials()).isFalse();

        connection.setCredentials(TOKEN, new CredentialBundleConverter(OLD_KEY));

        assertThat(connection.hasCredentials()).isTrue();
        assertThatThrownBy(() -> connection.credentials(new CredentialBundleConverter(NEW_KEY)))
                .isInstanceOf(EncryptionException.class);
    }

    @Test
    void shouldReportTheMarkOnlyForAConnectionThatRunsOnItsStoredCredential() {
        Instant failedAt = Instant.parse("2026-09-05T08:00:00Z");
        Connection pat = new Connection(
                new Workspace(),
                IntegrationKind.GITHUB,
                "acme",
                new ConnectionConfig.GitHubPatConfig("x", "x", Set.of()));
        pat.markCredentialRotationFailed(failedAt);
        Connection app = new Connection(
                new Workspace(),
                IntegrationKind.GITHUB,
                "acme",
                new ConnectionConfig.GitHubAppConfig(100L, null, null, Set.of()));
        app.markCredentialRotationFailed(failedAt);

        assertThat(pat.credentialsUnreadableSince()).isEqualTo(failedAt);
        // The App connection runs on its installation, not on the stored blob.
        assertThat(app.credentialsUnreadableSince()).isNull();
        assertThat(app.getCredentialsRotationFailedAt()).isEqualTo(failedAt);
    }

    @Test
    void shouldWithdrawAWaitingAlertOnlyWhenTheConnectionEnds() {
        Connection connection = connection();
        connection.transitionTo(IntegrationState.ACTIVE, "INITIATE", null);
        connection.changeAttention(Problem.CREDENTIAL_REVOKED);

        connection.transitionTo(IntegrationState.SUSPENDED, "SUSPEND", null);
        assertThat(connection.getAttentionProblem()).isEqualTo(Problem.CREDENTIAL_REVOKED);
        assertThat(connection.getAttentionRevision()).isEqualTo(1);

        connection.transitionTo(IntegrationState.UNINSTALLED, "DISCONNECT", null);
        assertThat(connection.getAttentionProblem()).isEqualTo(Problem.CREDENTIAL_REVOKED);
        assertThat(connection.getAttentionRevision()).isEqualTo(2);
    }

    private static Connection connection() {
        Workspace workspace = new Workspace();
        workspace.setId(7L);
        return new Connection(
                workspace,
                IntegrationKind.GITHUB,
                "100",
                new ConnectionConfig.GitHubAppConfig(100L, null, null, Set.of()));
    }
}
