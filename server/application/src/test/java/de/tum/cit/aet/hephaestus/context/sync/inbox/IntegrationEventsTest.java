package de.tum.cit.aet.hephaestus.context.sync.inbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.connections.contract.Event;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.connections.integrations.EventRouter;
import de.tum.cit.aet.hephaestus.context.connections.integrations.EventType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Observation;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderVersion;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.ConnectionClient;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Principal;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.context.connections.integrations.notebook.Note;
import de.tum.cit.aet.hephaestus.context.connections.integrations.notebook.NotebookProvider;
import de.tum.cit.aet.hephaestus.testconfig.PassThroughTransactionTemplate;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

@Tag("unit")
class IntegrationEventsTest {
    @Test
    void shouldRefuseAnEventThatNoKindOfTheToolDeclares() {
        var notebook = new NotebookProvider(Map.of()).integration();
        var kinds = notebook.read().parts().kinds().values();
        assertThat(kinds).anyMatch(kind -> kind.reports(EventType.COMMENT_ADDED));
        assertThat(kinds).noneMatch(kind -> kind.reports(EventType.ARCHIVED));
        var archives = new Integration<>(
                notebook.connect(),
                notebook.read(),
                notebook.sync(),
                notebook.access(),
                (Integration.Listen<String>) ignored -> List.of(observed(EventType.ARCHIVED)),
                notebook.actions());
        var event = new Event("notebook", "archived", 1L, Instant.EPOCH, "{}", null, 2L);

        assertThatThrownBy(() -> IntegrationEvents.deliver(
                        archives, "archived", event, mock(EventSteps.class), mock(), mock(), _ -> {
                            throw new AssertionError("An undeclared event must not open a connection");
                        }))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("The integration reported an undeclared event");
    }

    /** The history says since when it is complete, so it cannot depend on the settings of the Reviews. */
    @Test
    void shouldRecordANewItemButNoCommentWhileEventsStartNoReview() {
        var notebook = new NotebookProvider(
                        Map.of("7", new Note("7", "book", "author", "Words", Instant.EPOCH, "v1", true)))
                .integration();
        var receiver = new Receiver(1, 2);
        var transport = mock(Requests.Transport.class);
        var principal = new Principal(1, 2, 3, "notebook", "team", "bot");
        when(transport.principal()).thenReturn(principal);
        var routing = mock(EventRouter.Routing.class);
        when(routing.facts(any(), any(), any()))
                .thenReturn(new EventRouter.Facts(
                        true,
                        true,
                        Optional.empty(),
                        false,
                        false,
                        false,
                        false,
                        Optional.empty(),
                        Set.of(),
                        Set.of()));
        var steps = mock(EventSteps.class);
        when(steps.claimEvent()).thenReturn(true);
        for (var name : List.of("opened", "objection"))
            IntegrationEvents.deliver(
                    notebook,
                    name,
                    new Event("notebook", name, 1L, Instant.EPOCH, "{}", null, 2L),
                    steps,
                    new PassThroughTransactionTemplate(),
                    routing,
                    _ -> new ConnectionClient(receiver, transport, Set.of()));

        var recorded = ArgumentCaptor.forClass(Observation.Observed.class);
        verify(routing).record(recorded.capture(), eq(principal));
        assertThat(recorded.getValue().event().type()).isEqualTo(EventType.OPENED);
    }

    private static Observation observed(EventType type) {
        return new Observation(
                type,
                "7",
                "archived",
                Optional.of(new ProviderVersion("v1")),
                Optional.empty(),
                Optional.empty(),
                Optional.empty(),
                Observation.Actor.PERSON,
                Optional.of("author"),
                Optional.empty(),
                Observation.Address.SHARED);
    }
}
