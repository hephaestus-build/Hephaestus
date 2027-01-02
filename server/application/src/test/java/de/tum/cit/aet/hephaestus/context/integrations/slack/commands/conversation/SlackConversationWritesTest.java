package de.tum.cit.aet.hephaestus.context.integrations.slack.commands.conversation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageTeam;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.context.connections.connection.RecordedConnections.MessageHistory;
import de.tum.cit.aet.hephaestus.context.connections.connection.RecordedConnections.StoredTeam;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.context.integrations.slack.commands.conversation.SlackConversationWrites.Source;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.mockito.InjectMocks;
import org.mockito.Mock;

class SlackConversationWritesTest extends BaseUnitTest {

    private static final ConnectionFencingToken CONNECTION =
            new ConnectionFencingToken(42L, IntegrationKind.SLACK, 1L, 1L);

    @Mock
    private MessageTeams teams;

    @Mock
    private MessageHistory history;

    @InjectMocks
    private SlackConversationWrites writes;

    @Test
    void shouldNameTheConnectionOfTheTeamThatSentTheMessage() {
        when(teams.findActive(7L)).thenReturn(Optional.of(new MessageTeam(7L, "T1", null, CONNECTION, null)));

        assertThat(writes.source(new Receiver(7L, 42L), "T1")).contains(new Source(7L, CONNECTION, null));
    }

    @Test
    void shouldRefuseADifferentTeam() {
        when(teams.findActive(7L)).thenReturn(Optional.of(new MessageTeam(7L, "T2", null, CONNECTION, null)));

        assertThat(writes.source(new Receiver(7L, 42L), "T1")).isEmpty();
    }

    @Test
    void refusesAnEarlierInstallationOfTheSameTeam() {
        when(teams.findActive(7L)).thenReturn(Optional.of(new MessageTeam(7L, "T1", null, CONNECTION, null)));
        assertThat(writes.source(new Receiver(7L, 41L), "T1")).isEmpty();
    }

    @Test
    void appliesEditsAndDeletionsOnlyToTheInstallationThatReceivedThem() {
        when(history.findStored(7L)).thenReturn(List.of(new StoredTeam(7L, 42L, "T1", null, true)));
        assertThat(writes.storedWorkspace(new Receiver(7L, 42L), "T1")).contains(7L);
        assertThat(writes.storedWorkspace(new Receiver(7L, 41L), "T1")).isEmpty();
        assertThat(writes.storedWorkspace(new Receiver(7L, 42L), "T2")).isEmpty();
    }
}
