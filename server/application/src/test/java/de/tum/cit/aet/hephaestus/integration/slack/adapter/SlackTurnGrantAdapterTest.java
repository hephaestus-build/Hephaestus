package de.tum.cit.aet.hephaestus.integration.slack.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.connections.integration.core.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.integration.core.spi.ConnectionQueries;
import de.tum.cit.aet.hephaestus.core.authority.spi.PersonalContextGrants;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.integration.slack.conversation.SlackConversationIdentityResolver;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationAudience;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class SlackTurnGrantAdapterTest extends BaseUnitTest {
    private final ConnectionQueries connections = mock(ConnectionQueries.class);
    private final SlackConversationIdentityResolver identities = mock(SlackConversationIdentityResolver.class);
    private final PersonalContextGrants grants = mock(PersonalContextGrants.class);
    private final SlackTurnGrantAdapter adapter = new SlackTurnGrantAdapter(connections, identities, grants);

    @BeforeEach
    void connect() {
        var config = new ConnectionConfig.SlackConfig("T1", "UBOT", null, "Slack", null, Set.of());
        when(connections.findActive(1L, IntegrationKind.SLACK))
                .thenReturn(Optional.of(new ConnectionQueries.ConnectionSnapshot(3L, 1L, config)));
    }

    @Test
    void shouldRejectTheBoundDirectMessageWhenTheConnectionBelongsToAnotherTeam() {
        assertThat(adapter.allowsPersonalContext(1L, 2L, "slack:T2:D1:1.0", new ConversationAudience("T2", "D1", "U1")))
                .isFalse();
        verify(connections).findActive(1L, IntegrationKind.SLACK);
        verifyNoInteractions(identities, grants);
    }

    @Test
    void shouldRejectAnotherUsersDirectMessage() {
        when(identities.resolveActiveAccountId(1L, "T1", "UOTHER")).thenReturn(Optional.of(99L));
        assertThat(adapter.allowsPersonalContext(
                        1L, 2L, "slack:T1:D1:1.0", new ConversationAudience("T1", "D1", "UOTHER")))
                .isFalse();
        verifyNoInteractions(grants);
    }

    @Test
    void shouldRejectAnUnlinkedOrInactiveAccount() {
        when(identities.resolveActiveAccountId(1L, "T1", "U1")).thenReturn(Optional.empty());
        assertThat(adapter.allowsPersonalContext(1L, 2L, "slack:T1:D1:1.0", new ConversationAudience("T1", "D1", "U1")))
                .isFalse();
        verifyNoInteractions(grants);
    }
}
