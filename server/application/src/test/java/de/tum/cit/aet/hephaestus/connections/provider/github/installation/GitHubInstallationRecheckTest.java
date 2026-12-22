package de.tum.cit.aet.hephaestus.connections.provider.github.installation;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycleEvent;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionQueries;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionQueries.ConnectionView;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.provider.github.InstallationListener;
import de.tum.cit.aet.hephaestus.connections.provider.github.InstallationNotFoundException;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.connections.provider.github.credential.GitHubAppTokenService;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.springframework.transaction.support.TransactionTemplate;

class GitHubInstallationRecheckTest extends BaseUnitTest {

    private static final long CONNECTION = 42L;
    private static final long WORKSPACE = 5L;
    private static final long INSTALLATION = 77L;
    private static final long APP_ID = 7L;
    private static final ConnectionConfig APP = new GitHubAppConfig(INSTALLATION, APP_ID, null);

    @Mock
    private GitHubAppTokenService appTokens;

    @Mock
    private ConnectionQueries connections;

    @Mock
    private GitHubInstallationBinding binding;

    @Mock
    private InstallationListener work;

    @Mock
    private TransactionTemplate transactions;

    @InjectMocks
    private GitHubInstallationRecheck recheck;

    @BeforeEach
    void setUp() {
        when(appTokens.isAppConfigured()).thenReturn(true);
        lenient().when(appTokens.appId()).thenReturn(APP_ID);
    }

    /** The registry delivers the event again only if the listener fails. */
    @Test
    void shouldFailWhenGitHubDoesNotAnswer() {
        connectionIs(ConnectionState.ACTIVE, APP);
        when(appTokens.isInstallationSuspended(INSTALLATION))
                .thenThrow(new UncheckedIOException(new IOException("GitHub is down")));

        assertThatThrownBy(this::activated).isInstanceOf(UncheckedIOException.class);

        verifyNoInteractions(work, binding, transactions);
    }

    @Test
    void shouldReadNothingWhenTheConnectionEndedMeanwhile() {
        connectionIs(ConnectionState.DISCONNECTED, APP);

        activated();

        verify(appTokens, never()).isInstallationSuspended(anyLong());
    }

    @Test
    void shouldReadNothingWhenTheConnectionUsesAToken() {
        connectionIs(ConnectionState.ACTIVE, new GitHubPatConfig(null));

        activated();

        verify(appTokens, never()).isInstallationSuspended(anyLong());
    }

    /** GitHub answers 404 to an App for the installation of another App. */
    @Test
    void shouldKeepTheConnectionWhenTheServerNowUsesAnotherApp() {
        connectionIs(ConnectionState.ACTIVE, APP);
        when(appTokens.appId()).thenReturn(APP_ID + 1);
        lenient()
                .when(appTokens.isInstallationSuspended(INSTALLATION))
                .thenThrow(new InstallationNotFoundException(INSTALLATION));

        activated();

        verifyNoInteractions(work, binding);
    }

    @Test
    void shouldEndTheConnectionWhenItsOwnAppNoLongerHasTheInstallation() {
        connectionIs(ConnectionState.ACTIVE, APP);
        when(appTokens.isInstallationSuspended(INSTALLATION))
                .thenThrow(new InstallationNotFoundException(INSTALLATION));

        activated();

        verify(binding).end(INSTALLATION);
    }

    private void connectionIs(ConnectionState state, ConnectionConfig config) {
        when(connections.findByWorkspaceId(WORKSPACE))
                .thenReturn(List.of(new ConnectionView(CONNECTION, IntegrationKind.GITHUB, state, config, null, null)));
    }

    private void activated() {
        recheck.onActivated(new ConnectionLifecycleEvent.Activated(CONNECTION, WORKSPACE, IntegrationKind.GITHUB));
    }
}
