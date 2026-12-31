package de.tum.cit.aet.hephaestus.mentoring.integrations.slack.events;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.MessageTeam;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.events.SlackConversationWrites.Source;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.mockito.InjectMocks;
import org.mockito.Mock;

class SlackConversationWritesTest extends BaseUnitTest {

    private static final ConnectionFencingToken CONNECTION =
            new ConnectionFencingToken(42L, IntegrationKind.SLACK, 1L, 1L);

    @Mock
    private MessageTeams teams;

    @InjectMocks
    private SlackConversationWrites writes;

    @Test
    void shouldNameTheConnectionOfTheTeamThatSentTheMessage() {
        when(teams.findWorkspaceId("T1")).thenReturn(Optional.of(7L));
        when(teams.findActive(7L)).thenReturn(Optional.of(new MessageTeam(7L, "T1", null, CONNECTION, null)));

        assertThat(writes.source("T1")).contains(new Source(7L, CONNECTION));
    }

    @Test
    void shouldNameNoConnectionWhenAnotherTeamWasConnectedBetweenTheTwoReads() {
        when(teams.findWorkspaceId("T1")).thenReturn(Optional.of(7L));
        when(teams.findActive(7L)).thenReturn(Optional.of(new MessageTeam(7L, "T2", null, CONNECTION, null)));

        assertThat(writes.source("T1")).isEmpty();
    }
}
