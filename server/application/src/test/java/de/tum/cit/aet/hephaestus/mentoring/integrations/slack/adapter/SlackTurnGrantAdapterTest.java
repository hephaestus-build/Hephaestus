package de.tum.cit.aet.hephaestus.mentoring.integrations.slack.adapter;

import static de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures.messageTeam;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.mentoring.conversation.ConversationAudience;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.conversation.SlackConversationIdentityResolver;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.authority.spi.PersonalContextGrants;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class SlackTurnGrantAdapterTest extends BaseUnitTest {
    private final MessageTeams teams = mock(MessageTeams.class);
    private final SlackConversationIdentityResolver identities = mock(SlackConversationIdentityResolver.class);
    private final PersonalContextGrants grants = mock(PersonalContextGrants.class);
    private final SlackTurnGrantAdapter adapter = new SlackTurnGrantAdapter(teams, identities, grants);

    @BeforeEach
    void connect() {
        when(teams.findActive(1L)).thenReturn(Optional.of(messageTeam("T1", null)));
    }

    @Test
    void shouldRejectTheBoundDirectMessageWhenTheConnectionBelongsToAnotherTeam() {
        assertThat(adapter.allowsPersonalContext(1L, 2L, "slack:T2:D1:1.0", new ConversationAudience("T2", "D1", "U1")))
                .isFalse();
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
