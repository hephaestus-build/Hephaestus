package de.tum.cit.aet.hephaestus.mentoring.integrations.slack.capture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackThread;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackThreadRepository;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.item.ChannelReaders;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.chat.item.ThreadProjection;
import de.tum.cit.aet.hephaestus.work.evidence.capture.ConversationContextRequest;
import de.tum.cit.aet.hephaestus.work.evidence.capture.ConversationContextRequest.Access;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.springframework.transaction.support.TransactionOperations;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

class SlackThreadsCaptureSourceTest extends BaseUnitTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Mock
    private ThreadProjection projection;

    @Mock
    private SlackThreadRepository threads;

    @Mock
    private ChannelReaders readers;

    @Test
    void contributesTheProjectedConversationsAndNamesEachStoredThread() throws Exception {
        SlackThreadsCaptureSource source = new SlackThreadsCaptureSource(
                projection, threads, objectMapper, readers, TransactionOperations.withoutTransaction());
        var projected = objectMapper.createObjectNode().put("source", "slack");
        projected
                .putArray("conversations")
                .addObject()
                .put("teamId", "T1")
                .put("channel", "C1")
                .put("threadTs", "1.5");
        when(projection.participated(11L, 22L)).thenReturn(List.of(33L, 34L));
        when(readers.checkBatch(11L, 22L, List.of(33L, 34L)))
                .thenReturn(Optional.of(() -> Map.of(33L, mock(ChannelReaders.Checked.class))));
        when(projection.buildPayload(11L, 22L, Set.of(33L))).thenReturn(projected);
        var stored = mock(SlackThread.class);
        when(stored.getId()).thenReturn(33L);
        when(threads.findByWorkspaceIdAndSlackTeamIdAndSlackChannelIdAndSlackThreadTs(11L, "T1", "C1", "1.5"))
                .thenReturn(Optional.of(stored));
        var sources = mock(ConversationContextRequest.Sources.class);

        Map<String, byte[]> files = new HashMap<>();
        source.contribute(
                new ConversationContextRequest(11L, 22L, UUID.randomUUID(), null, Access.FULL, sources), files);

        assertThat(files).containsOnlyKeys(SlackThreadsCaptureSource.OUTPUT_KEY);
        JsonNode payload =
                objectMapper.readTree(Objects.requireNonNull(files.get(SlackThreadsCaptureSource.OUTPUT_KEY)));
        assertThat(payload.path("source").asString()).isEqualTo("slack");
        verify(sources).chatThread(33L, SlackThreadsCaptureSource.OUTPUT_KEY);
    }
}
