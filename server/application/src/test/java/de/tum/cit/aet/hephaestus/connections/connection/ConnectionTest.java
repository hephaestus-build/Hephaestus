package de.tum.cit.aet.hephaestus.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.ConnectionProblem;
import de.tum.cit.aet.hephaestus.connections.ConnectionProblemAction;
import de.tum.cit.aet.hephaestus.connections.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.connections.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.access.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackConfig;
import de.tum.cit.aet.hephaestus.platform.security.EncryptionException;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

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

        assertThat(connection.getCredentialsReencryptionFailedAt()).isNull();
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
        Connection pat = new Connection(1L, IntegrationKind.GITHUB, new GitHubPatConfig(null));
        pat.markCredentialRotationFailed(failedAt);
        Connection app = new Connection(1L, IntegrationKind.GITHUB, new GitHubAppConfig(100L, null));
        app.markCredentialRotationFailed(failedAt);

        ConnectionFixtures.reachState(pat, ConnectionState.ACTIVE);
        ConnectionFixtures.reachState(app, ConnectionState.ACTIVE);

        assertThat(pat.problem())
                .isEqualTo(new ConnectionProblem(
                        ConnectionProblemType.CREDENTIAL_UNREADABLE, ConnectionProblemAction.REPLACE_TOKEN, failedAt));
        // The App connection runs on its installation, not on the stored blob.
        assertThat(app.problem()).isNull();
        assertThat(app.getCredentialsReencryptionFailedAt()).isEqualTo(failedAt);
    }

    /** The text belongs to the row, not to the account, so nothing that names the account can make a credential unreadable. */
    @Test
    void shouldReadItsCredentialAfterItsSettingsChanged() {
        var converter = new CredentialBundleConverter(OLD_KEY);
        Connection first = new Connection(7L, IntegrationKind.SLACK, new SlackConfig("T1", "Before", null));
        first.setCredentials(TOKEN, converter);

        first.setConfig(new SlackConfig("T1", "U1", null, "After", 7));

        assertThat(first.credentials(converter)).contains(TOKEN);
    }

    @Test
    void shouldNotReadTheCredentialOfAnotherConnectionToTheSameAccount() {
        var converter = new CredentialBundleConverter(OLD_KEY);
        Connection first = connection();
        first.setCredentials(TOKEN, converter);
        Connection second = connection();
        ReflectionTestUtils.setField(second, "credentialsEncrypted", first.getCredentialsEncrypted());
        ReflectionTestUtils.setField(second, "credentialsKeyVersion", first.getCredentialsKeyVersion());

        assertThatThrownBy(() -> second.credentials(converter)).isInstanceOf(EncryptionException.class);
    }

    private static Connection connection() {
        return new Connection(7L, IntegrationKind.GITHUB, new GitHubAppConfig(100L, null));
    }
}
