package de.tum.cit.aet.hephaestus.delivery.action.thread;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnection;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.delivery.action.ActionCheck;
import de.tum.cit.aet.hephaestus.delivery.action.ActionKind;
import de.tum.cit.aet.hephaestus.delivery.action.CheckResult;
import de.tum.cit.aet.hephaestus.delivery.contract.MessageOwner;
import de.tum.cit.aet.hephaestus.delivery.spi.ThreadResolutionWriter;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.ObjectMapper;

@Tag("unit")
class ThreadRestoreCheckTest {
    @ParameterizedTest
    @MethodSource("states")
    void shouldReadTheAskedStateWithoutWriting(
            IntegrationKind kind, @Nullable Boolean state, CheckResult.Decision expected) {
        var id = UUID.randomUUID();
        var address = new MessageOwner.Address(id, "thread", "comment");
        var place = new MessageOwner.ThreadPlace(
                1L, 2L, 3L, kind.name(), 4L, null, "https://example.test", "work", address, "v1", null);
        var owner = mock(MessageOwner.Threads.class);
        var messages = mock(ThreadMessages.class);
        var sources = mock(ActiveConnections.class);
        var connection = mock(ActiveConnection.class);
        var writer = mock(ThreadResolutionWriter.class);
        var mapper = new ObjectMapper();
        var payload =
                mapper.createObjectNode().put("resolutionId", id.toString()).put("generation", 1);
        when(messages.pending(1L, new ThreadMessages.Payload(id, 1))).thenReturn(true);
        when(owner.place(1L, id, 1, true)).thenReturn(place);
        when(owner.connectionId(1L, id)).thenReturn(Optional.of(4L));
        when(writer.kind()).thenReturn(kind);
        when(sources.findActive(1L, 4L)).thenReturn(Optional.of(connection));
        when(connection.connectionId()).thenReturn(4L);
        when(connection.kind()).thenReturn(kind);
        when(connection.isAt(place.serverUrl())).thenReturn(true);
        when(writer.readResolved(place, address)).thenReturn(state);
        var adapter = new ThreadMessageAdapter(messages, owner, List.of(writer), sources, mapper);
        var check = new ActionCheck(
                id, 1L, ActionKind.WORK_THREAD, "key", "delivery", payload, null, null, Instant.EPOCH, false);

        when(connection.has(ConnectionProblemType.PROVIDER_SUSPENDED)).thenReturn(true, false);
        assertThat(adapter.toolPaused(1L, payload)).isTrue();
        assertThat(adapter.toolPaused(1L, payload)).isFalse();
        assertThat(adapter.check(check)).isEqualTo(expected);
        when(sources.findActive(1L, 4L)).thenReturn(Optional.empty());
        assertThat(adapter.check(check)).isEqualTo(new CheckResult.Unknown());
        verify(writer, times(3)).kind();
        verify(writer).readResolved(place, address);
        verifyNoMoreInteractions(writer);
    }

    private static Stream<Arguments> states() {
        return Stream.of(IntegrationKind.GITHUB, IntegrationKind.GITLAB)
                .flatMap(kind -> Stream.of(
                        Arguments.of(kind, true, new CheckResult.Found(null)),
                        Arguments.of(kind, false, new CheckResult.Absent()),
                        Arguments.of(kind, null, new CheckResult.Unknown())));
    }
}
