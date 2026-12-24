package de.tum.cit.aet.hephaestus.connections.connection.oauth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountIssuanceHolds;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectAttempt;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectAttempts;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceRoots;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.mockito.Mock;

/**
 * Unit tests for {@link OAuthStateNonceStore}'s service-layer plumbing: input validation (blank
 * rejection on {@code issue}/{@code tryConsume}) and skip-on-collision at issue time. The load-bearing
 * atomicity it delegates to {@code OAuthStateNonceRepository.markConsumedInWorkspace} — and the consume-once /
 * concurrency contract — is proven against real SQL by {@code OAuthStateNonceStoreIntegrationTest}.
 */
class OAuthStateNonceStoreTest extends BaseUnitTest {

    @Mock
    private OAuthStateNonceRepository repository;

    @Mock
    private WorkspaceRoots workspaces;

    @Mock
    private ConnectionRepository connections;

    @Mock
    private AccountIssuanceHolds accounts;

    private OAuthStateNonceStore store;

    @BeforeEach
    void setUp() {
        store = new OAuthStateNonceStore(repository, new ConnectAttempts(connections), workspaces, accounts);
    }

    @Test
    void issuePersistsRow() {
        when(repository.existsById("abc")).thenReturn(false);
        when(workspaces.beginConnection(7L)).thenReturn(new Workspace());
        when(connections.findByWorkspaceIdAndKind(7L, IntegrationKind.GITHUB)).thenReturn(List.of());

        store.issue("abc", 7L, IntegrationKind.GITHUB, Instant.parse("2025-01-01T00:00:00Z"), 5L);

        verify(repository).save(any(OAuthStateNonce.class));
    }

    @Test
    void issueRejectsCollision() {
        when(repository.existsById("abc")).thenReturn(true);

        assertThatThrownBy(
                        () -> store.issue("abc", 7L, IntegrationKind.GITHUB, Instant.parse("2025-01-01T00:00:00Z"), 5L))
                .isInstanceOf(IllegalStateException.class);

        verify(repository, never()).save(any(OAuthStateNonce.class));
    }

    @Test
    void issueRejectsBlank() {
        assertThatThrownBy(() -> store.issue(null, 1L, IntegrationKind.GITHUB, Instant.now(), 5L))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> store.issue("", 1L, IntegrationKind.GITHUB, Instant.now(), 5L))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void tryConsumeRejectsBlank() {
        assertThat(store.tryConsume(null, new ConnectAttempt(1, IntegrationKind.GITHUB, Instant.now(), 5L)))
                .isFalse();
        assertThat(store.tryConsume("", new ConnectAttempt(1, IntegrationKind.GITHUB, Instant.now(), 5L)))
                .isFalse();
        verify(accounts, never()).holdActiveAccount(ArgumentMatchers.anyLong());
        verify(repository, never())
                .markConsumedInWorkspace(
                        any(), any(), ArgumentMatchers.anyLong(), any(), any(), ArgumentMatchers.anyLong());
    }
    // The full consume-once-then-reject sequence (and its concurrency) is proven against real SQL by
    // OAuthStateNonceStoreIntegrationTest; a mock "thin mapper" replay of it here added no signal.
}
