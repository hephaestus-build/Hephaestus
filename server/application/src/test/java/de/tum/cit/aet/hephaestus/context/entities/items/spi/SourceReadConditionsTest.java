package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import static de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures.messageTeam;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.access.spi.ItemSourceAccess;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageTeam;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageUse;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.context.entities.items.chat.item.ThreadEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.chat.item.ThreadProjection.ThreadReadability;
import de.tum.cit.aet.hephaestus.context.evidence.submission.adapter.CapturedWorkSource;
import de.tum.cit.aet.hephaestus.context.evidence.submission.capture.CapturedVersionFacts;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.documentation.OutlineDocumentPermission;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.item.DocumentItemSource;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMessageRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackThreadRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.queries.item.SlackThreadProjector;
import de.tum.cit.aet.hephaestus.context.integrations.slack.queries.item.ThreadItemSource;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class SourceReadConditionsTest extends BaseUnitTest {
    private static final SourceUsePurpose PURPOSE = SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW;
    private static final SourceReadAudience HUMAN = SourceReadAudience.HUMAN_RECORDED_STANDING;
    private final CapturedVersionFacts captured = mock();
    private final CapturedWorkSource board = new CapturedWorkSource(captured);
    private final SlackThreadRepository threads = mock();
    private final SlackMessageRepository messages = mock();
    private final MessageTeams connections = mock();
    private final SlackThreadProjector projector = mock();
    private final ThreadItemSource thread =
            new ThreadItemSource(threads, messages, projector, mock(), mock(), connections);

    @Test
    void shouldReadNothingWhenTheKindOrSourceIsWrong() {
        OutlineDocumentPermission permission = mock();
        var document = new DocumentItemSource(mock(), mock(), permission);
        for (ItemSourceAccess source : List.<ItemSourceAccess>of(board, document, thread)) {
            assertThat(source.permits(new ItemRef(7, 1, new ItemKind("other.kind"), null), PURPOSE))
                    .isFalse();
        }
        verifyNoInteractions(permission, captured, threads);
    }

    @Test
    void shouldReadOnlyStandingRootBoardsForProcessing() {
        var kind = new ItemKind(ItemKind.CAPTURED_BOARD);
        var item = new ItemRef(7, 1, kind, null);
        assertThat(board.permits(new ItemRef(7, 1, kind, null), PURPOSE)).isFalse();
        assertThat(board.permits(item, PURPOSE, HUMAN)).isFalse();
        verify(captured).boardId(item);
        when(captured.boardId(item)).thenReturn(Optional.of(2L));
        when(captured.ofWorks(7, List.of(2L)))
                .thenReturn(List.of(new CapturedVersionFacts.Fact(2, "other.kind", 4, UUID.randomUUID(), 1, true)));
        assertThat(board.permits(item, PURPOSE)).isFalse();
        verify(captured).ofWorks(7, List.of(2L));
        verify(captured, times(2)).boardId(item);
        verifyNoMoreInteractions(captured);
    }

    @Test
    void shouldRequireANonblankTeamBeforeReadingTurns() {
        var item = new ItemRef(7, 1, ThreadEvents.THREAD, 1L);
        SlackThreadRepository.SettledCandidateRow candidate = mock();
        when(threads.threadId(item)).thenReturn(2L);
        when(threads.findConsentedCandidateRow(7, 2)).thenReturn(Optional.of(candidate));
        when(connections.findUse(7, 1)).thenReturn(new MessageUse(messageTeam(" ", null), false));
        assertThat(thread.permits(item, PURPOSE, HUMAN)).isFalse();
        verifyNoInteractions(candidate, messages);
    }

    @Test
    void shouldProcessOnlyAReadableProjection() {
        var item = connectedThread();
        for (var result : ThreadReadability.values()) {
            when(projector.threadReadability(7, "T1", "C1", "1.0")).thenReturn(result);
            assertThat(thread.permits(item, PURPOSE)).as(result.name()).isEqualTo(result == ThreadReadability.READABLE);
        }
        verifyNoInteractions(messages);
    }

    private ItemRef connectedThread() {
        var item = new ItemRef(7, 1, ThreadEvents.THREAD, 1L);
        SlackThreadRepository.SettledCandidateRow candidate = mock();
        when(threads.threadId(item)).thenReturn(2L);
        when(threads.findConsentedCandidateRow(7, 2)).thenReturn(Optional.of(candidate));
        when(candidate.getConnectionId()).thenReturn(1L);
        when(candidate.getSlackChannelId()).thenReturn("C1");
        when(candidate.getSlackTeamId()).thenReturn("T1");
        when(candidate.getSlackThreadTs()).thenReturn("1.0");
        when(connections.findUse(7, 1))
                .thenReturn(new MessageUse(
                        new MessageTeam(7, "T1", null, messageTeam("T1", null).connection(), null), false));
        return item;
    }

    @Test
    void shouldStopBeforeCountingVisibleTurnsWhenNoLiveTurnRemains() {
        var item = connectedThread();
        assertThat(thread.permits(item, PURPOSE, HUMAN)).isFalse();
        verify(threads).threadId(item);
        verify(threads).findConsentedCandidateRow(7, 2);
        verify(connections).findUse(7, 1);
        verify(messages).countLiveTurns(7, "T1", "C1", "1.0");
        verifyNoMoreInteractions(threads, connections, messages);
    }
}
