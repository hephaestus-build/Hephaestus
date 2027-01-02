package de.tum.cit.aet.hephaestus.context.connections.connection;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.connection.OutlineConfig;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.Optional;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class SharedTokenChecksTest extends BaseUnitTest {
    private final ConnectionRepository connections = mock(ConnectionRepository.class);
    private final SharedTokens sharedTokens = mock(SharedTokens.class);
    private final SharedTokenChecks checks = new SharedTokenChecks(connections, sharedTokens);

    @Test
    void shouldCompareTheKindWhoseTokenOrConnectionChanged() {
        stored(IntegrationKind.GITLAB, new GitLabConfig("https://gitlab.com", 42L, null));

        checks.on(new ConnectionCredentialsReplacedEvent(5L, 7L, IntegrationKind.GITLAB, null, null));
        checks.on(new ConnectionLifecycleEvent.Deactivated(5L, 7L, IntegrationKind.GITLAB, 2, true));

        verify(sharedTokens, times(2)).compare(IntegrationKind.GITLAB);
    }

    /** One Outline key can serve two workspaces, so nothing may name it. */
    @Test
    void shouldCompareNothingWhenHephaestusDoesNotRenewTheToken() {
        stored(IntegrationKind.OUTLINE, new OutlineConfig("https://outline.example.test", "team"));

        checks.on(new ConnectionCredentialsReplacedEvent(5L, 7L, IntegrationKind.OUTLINE, null, null));
        checks.on(new ConnectionLifecycleEvent.Deactivated(5L, 7L, IntegrationKind.OUTLINE, 2, true));

        verifyNoInteractions(sharedTokens);
    }

    /** The publication would otherwise repeat until it is exhausted, although the regular token check repairs it. */
    @Test
    void shouldCompleteTheEventWhenTheComparisonFails() {
        stored(IntegrationKind.GITLAB, new GitLabConfig("https://gitlab.com", 42L, null));
        when(sharedTokens.compare(any())).thenThrow(new IllegalStateException("database unavailable"));

        assertThatCode(() ->
                        checks.on(new ConnectionCredentialsReplacedEvent(5L, 7L, IntegrationKind.GITLAB, null, null)))
                .doesNotThrowAnyException();
    }

    private void stored(IntegrationKind kind, ConnectionConfig config) {
        when(connections.findByIdAndWorkspaceId(5L, 7L)).thenReturn(Optional.of(new Connection(7L, kind, config)));
    }
}
