package de.tum.cit.aet.hephaestus.mentoring.conversation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.event.AiChoiceChangedEvent;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycleEvent;
import de.tum.cit.aet.hephaestus.connections.connection.RecordedConnections.EndedConnection;
import de.tum.cit.aet.hephaestus.connections.connection.RecordedConnections.EndedConnections;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.contract.AgentContextChangedEvent;
import de.tum.cit.aet.hephaestus.work.contract.ScmMirrorErasedEvent;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryMonitoringChangedEvent;
import de.tum.cit.aet.hephaestus.workspaces.event.RepositoryWithdrawnFromWorkspaceEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.LongStream;
import org.junit.jupiter.api.Test;
import org.springframework.context.PayloadApplicationEvent;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

class ConversationContextChangesTest extends BaseUnitTest {

    @Test
    void shouldTellTheWorkersOfTheWorkspaceWhenWhatItsTurnsMayReadChanges() {
        List<Object> published = new ArrayList<>();
        var changes = new ConversationContextChanges(published::add, mock(ConversationRepository.class), mock());

        changes.visibilityChanged(new AgentContextChangedEvent(1));
        changes.monitoringChanged(new RepositoryMonitoringChangedEvent(2, 3L, List.of(5L)));
        changes.mirrorErased(new ScmMirrorErasedEvent(3, 9L, List.of(5L)));
        changes.repositoryWithdrawn(new RepositoryWithdrawnFromWorkspaceEvent(4, List.of(5L)));

        assertThat(published)
                .containsExactly(
                        new ConversationLedgerEvents.ContextChanged(1),
                        new ConversationLedgerEvents.ContextChanged(2),
                        new ConversationLedgerEvents.ContextChanged(3),
                        new ConversationLedgerEvents.ContextChanged(4));
    }

    @Test
    void shouldTellTheWorkersOfTheWorkspaceWhenTheConnectionOfAToolEnds() {
        List<Object> published = new ArrayList<>();
        try (var context = new AnnotationConfigApplicationContext()) {
            context.registerBean(ConversationRepository.class, () -> mock(ConversationRepository.class));
            var connections = mock(EndedConnections.class);
            context.registerBean(EndedConnections.class, () -> connections);
            var ended = new ConnectionLifecycleEvent.Deactivated(9, 5, IntegrationKind.OUTLINE, 2, true);
            when(connections.find(ended))
                    .thenReturn(Optional.of(new EndedConnection(2, null)))
                    .thenReturn(Optional.empty());
            context.register(ConversationContextChanges.class);
            context.addApplicationListener(event -> {
                if (event instanceof PayloadApplicationEvent<?> payload) published.add(payload.getPayload());
            });
            context.refresh();

            context.publishEvent(ended);
            context.publishEvent(ended);
        }

        assertThat(published).containsOnlyOnce(new ConversationLedgerEvents.ContextChanged(5));
    }

    @Test
    void shouldTellEveryWorkspaceOfTheAccountInIdOrderWhenItsAiChoiceChanges() {
        List<Object> published = new ArrayList<>();
        ConversationRepository conversations = mock(ConversationRepository.class);
        when(conversations.findMemberWorkspaceIds(9L)).thenReturn(List.of(5L, 4L));

        new ConversationContextChanges(published::add, conversations, mock())
                .aiChoiceChanged(new AiChoiceChangedEvent(9));

        assertThat(published)
                .containsExactly(
                        new ConversationLedgerEvents.ContextChanged(4), new ConversationLedgerEvents.ContextChanged(5));
    }

    /** #5795: a change for some accounts names them; none names nobody; too many tell the whole workspace. */
    @Test
    void shouldNameTheAccountsOfAChangeUpToTheNotificationLimit() {
        List<Object> published = new ArrayList<>();
        var changes = new ConversationContextChanges(published::add, mock(ConversationRepository.class), mock());

        changes.changed(1, List.of());
        changes.changed(1, List.of(7L, 7L));
        changes.changed(
                1,
                LongStream.rangeClosed(1, ConversationContextChanges.MAX_ACCOUNTS + 1)
                        .boxed()
                        .toList());

        assertThat(published)
                .containsExactly(
                        new ConversationLedgerEvents.ContextChanged(1, List.of(7L)),
                        new ConversationLedgerEvents.ContextChanged(1));
        var narrowed = (ConversationLedgerEvents.ContextChanged) published.getFirst();
        assertThat(narrowed.reaches(7)).isTrue();
        assertThat(narrowed.reaches(8)).isFalse();
        assertThat(new ConversationLedgerEvents.ContextChanged(1).reaches(8)).isTrue();
    }

    /**
     * #5795: the accounts travel in the ledger notification. A payload of the earlier release, without them, still reads
     * as a change of the whole workspace.
     */
    @Test
    void shouldCarryTheAccountsOfAContextChangeThroughTheLedgerPayload() {
        ObjectMapper mapper = JsonMapper.builder().build();
        var narrowed = new ConversationLedgerEvents.ContextChanged(1, List.of(7L, 9L));

        String payload =
                mapper.writerFor(ConversationLedgerEvents.LedgerChanged.class).writeValueAsString(narrowed);

        assertThat(mapper.readValue(payload, ConversationLedgerEvents.LedgerChanged.class))
                .isEqualTo(narrowed);
        var earlier = mapper.readValue(
                "{\"type\":\"context\",\"workspaceId\":1}", ConversationLedgerEvents.LedgerChanged.class);
        assertThat(earlier).isEqualTo(new ConversationLedgerEvents.ContextChanged(1));
    }
}
