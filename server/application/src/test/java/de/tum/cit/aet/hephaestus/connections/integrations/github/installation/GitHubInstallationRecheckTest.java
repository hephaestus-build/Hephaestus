package de.tum.cit.aet.hephaestus.connections.integrations.github.installation;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProvisioning;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionSettings;
import de.tum.cit.aet.hephaestus.connections.connection.StoredConnectionQuery;
import de.tum.cit.aet.hephaestus.connections.connection.StoredConnectionQuery.StoredConnection;
import de.tum.cit.aet.hephaestus.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.connections.integrations.github.InstallationNotFoundException;
import de.tum.cit.aet.hephaestus.connections.integrations.github.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.connections.integrations.github.connection.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.connections.integrations.github.credential.GitHubAppTokenService;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;

class GitHubInstallationRecheckTest extends BaseUnitTest {

    private static final long CONNECTION = 42L;
    private static final long WORKSPACE = 5L;
    private static final long INSTALLATION = 77L;
    private static final long APP_ID = 7L;
    private static final ConnectionConfig APP = new GitHubAppConfig(INSTALLATION, APP_ID, null);

    @Mock
    private GitHubAppTokenService appTokens;

    @Mock
    private StoredConnectionQuery connections;

    @Mock
    private GitHubInstallationBinding binding;

    private GitHubInstallationRecheck recheck;

    @BeforeEach
    void setUp() {
        when(appTokens.isAppConfigured()).thenReturn(true);
        lenient().when(appTokens.appId()).thenReturn(APP_ID);
        var connector = new InstallationConnector(
                mock(ConnectionProvisioning.class), connections, mock(ConnectionSettings.class));
        recheck = new GitHubInstallationRecheck(appTokens, connector, binding);
    }

    /** Connection asks again only if the check fails. */
    @Test
    void shouldFailWhenGitHubDoesNotAnswer() {
        activeIs(CONNECTION, APP);
        when(appTokens.isInstallationSuspended(INSTALLATION))
                .thenThrow(new UncheckedIOException(new IOException("GitHub is down")));

        assertThatThrownBy(this::check).isInstanceOf(UncheckedIOException.class);

        verifyNoInteractions(binding);
    }

    @Test
    void shouldReadNothingWhenTheConnectionEndedMeanwhile() {
        check();

        verify(appTokens, never()).isInstallationSuspended(anyLong());
    }

    @Test
    void shouldReadNothingWhenAnotherConnectionReplacedItMeanwhile() {
        when(connections.findActive(new WorkspaceConnectionRef(IntegrationKind.GITHUB, WORKSPACE, null, CONNECTION)))
                .thenReturn(Optional.empty());

        check();

        verify(appTokens, never()).isInstallationSuspended(anyLong());
    }

    @Test
    void shouldReadNothingWhenTheConnectionUsesAToken() {
        activeIs(CONNECTION, new GitHubPatConfig(null));

        check();

        verify(appTokens, never()).isInstallationSuspended(anyLong());
    }

    /** GitHub answers 404 to an App for the installation of another App. */
    @Test
    void shouldKeepTheConnectionWhenTheServerNowUsesAnotherApp() {
        activeIs(CONNECTION, APP);
        when(appTokens.appId()).thenReturn(APP_ID + 1);
        lenient()
                .when(appTokens.isInstallationSuspended(INSTALLATION))
                .thenThrow(new InstallationNotFoundException(INSTALLATION));

        check();

        verifyNoInteractions(binding);
    }

    @Test
    void shouldEndTheConnectionWhenItsOwnAppNoLongerHasTheInstallation() {
        activeIs(CONNECTION, APP);
        when(appTokens.isInstallationSuspended(INSTALLATION))
                .thenThrow(new InstallationNotFoundException(INSTALLATION));

        check();

        verify(binding).end(INSTALLATION);
    }

    @Test
    void shouldReportTheSuspensionThatBeganBeforeTheConnection() {
        activeIs(CONNECTION, APP);
        when(appTokens.isInstallationSuspended(INSTALLATION)).thenReturn(true);

        check();

        verify(binding).reportSuspension(INSTALLATION, true);
        verify(binding, never()).reportSuspension(INSTALLATION, false);
    }

    /** The event that ended the suspension can run between the read and the report. */
    @Test
    void shouldReportTheEndOfTheSuspensionWhenItEndedMeanwhile() {
        activeIs(CONNECTION, APP);
        when(appTokens.isInstallationSuspended(INSTALLATION)).thenReturn(true, false);

        check();

        var order = inOrder(binding);
        order.verify(binding).reportSuspension(INSTALLATION, true);
        order.verify(binding).reportSuspension(INSTALLATION, false);
    }

    private void activeIs(long id, ConnectionConfig config) {
        when(connections.findActive(new WorkspaceConnectionRef(IntegrationKind.GITHUB, WORKSPACE, null, id)))
                .thenReturn(Optional.of(new StoredConnection(
                        WORKSPACE,
                        new ConnectionFencingToken(id, IntegrationKind.GITHUB, 1, 1),
                        true,
                        config,
                        true,
                        null,
                        null)));
    }

    private void check() {
        recheck.check(WORKSPACE, CONNECTION);
    }
}
