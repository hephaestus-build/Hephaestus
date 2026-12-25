package de.tum.cit.aet.hephaestus.mentor.feedback.delivery;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderReply;
import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.delivery.action.ActionAttempt;
import de.tum.cit.aet.hephaestus.delivery.action.ActionKind;
import de.tum.cit.aet.hephaestus.delivery.spi.CopyReadRequest;
import de.tum.cit.aet.hephaestus.delivery.spi.CopyReadback;
import de.tum.cit.aet.hephaestus.delivery.spi.CopyUpdateKind;
import de.tum.cit.aet.hephaestus.delivery.spi.CopyUpdateReceipt;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackAnchor;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyReader;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackSendAction;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackTarget;
import de.tum.cit.aet.hephaestus.delivery.spi.LineNoteWriter;
import de.tum.cit.aet.hephaestus.mentor.feedback.Feedback;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackCopy;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackCopyRepository;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackRepository;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackVisibilityService;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.testconfig.FeedbackTestMarkers;
import de.tum.cit.aet.hephaestus.work.evidence.CitationSide;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.node.JsonNodeFactory;

/** An edit of two posted notes while the provider limits its requests, shows other notes, or the lineage closes. */
@Tag("unit")
class FeedbackOwnCopyEditorTest {
    private static final long WORKSPACE = 1;
    private static final FeedbackAnchor ANCHOR = new FeedbackAnchor("src/App.java", 8, 8, CitationSide.NEW);
    private static final ProviderReply.ThrottleException LIMIT = new ProviderReply.ThrottleException(Instant.EPOCH);

    private final FeedbackCopyRepository copies = mock(FeedbackCopyRepository.class);
    private final FeedbackRepository feedback = mock(FeedbackRepository.class);
    private final FeedbackSendTransactions transactions = mock(FeedbackSendTransactions.class);
    private final FeedbackCopyReader reader = mock(FeedbackCopyReader.class);
    private final LineNoteWriter writer = mock(LineNoteWriter.class);
    private final FeedbackVisibilityService visibility = mock(FeedbackVisibilityService.class);
    private final FeedbackTarget target = mock(FeedbackTarget.class);
    private final UUID previous = UUID.randomUUID();
    private final UUID edit = UUID.randomUUID();
    private FeedbackCopy first = note(edit, 1, FeedbackCopyState.PLANNED);
    private final FeedbackCopy second = note(edit, 2, FeedbackCopyState.PLANNED);
    private final ActionAttempt owner = new ActionAttempt(
            UUID.randomUUID(),
            WORKSPACE,
            ActionKind.DELIVER_FEEDBACK,
            "feedback:" + edit + ":1:EDIT",
            "v0:key",
            JsonNodeFactory.instance.objectNode(),
            1,
            1,
            false,
            false,
            null,
            proof -> proof.getAsBoolean(),
            null);

    @BeforeEach
    void setUp() {
        var integration = mock(WorkspaceConnectionRef.class);
        when(integration.kind()).thenReturn(IntegrationKind.GITLAB);
        when(target.integration()).thenReturn(integration);
        when(reader.kind()).thenReturn(IntegrationKind.GITLAB);
        when(writer.kind()).thenReturn(IntegrationKind.GITLAB);
        when(feedback.findByIdAndWorkspaceId(previous, WORKSPACE))
                .thenReturn(Optional.of(Feedback.builder()
                        .id(previous)
                        .workspaceId(WORKSPACE)
                        .developerId(2)
                        .composition(JsonNodeFactory.instance.objectNode())
                        .build()));
        when(copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(WORKSPACE, previous))
                .thenReturn(List.of(
                        note(previous, 1, FeedbackCopyState.POSTED), note(previous, 2, FeedbackCopyState.POSTED)));
        when(reader.read(eq(target), anyList())).thenAnswer(call -> {
            CopyReadRequest asked = call.<List<CopyReadRequest>>getArgument(1).getFirst();
            return List.of(new CopyReadback(
                    asked.copyId(), CopyReadback.Status.FOUND, "words", "words", ANCHOR, false, false));
        });
        when(writer.editOwn(eq(target), anyList())).thenAnswer(call -> {
            var copy = call.<List<LineNoteWriter.OwnedEdit>>getArgument(1)
                    .getFirst()
                    .copy();
            return List.of(new CopyUpdateReceipt(copy.copyId(), CopyUpdateKind.EDITED, copy.externalRef(), null, null));
        });
        when(transactions.fenceEdit(anyLong(), any(), any(), any(), any())).thenReturn(true);
    }

    @Test
    void shouldWaitWhenTheProviderLimitsTheReadBeforeTheFirstWrite() {
        when(reader.read(eq(target), anyList())).thenThrow(new IllegalStateException("The read failed", LIMIT));

        assertThat(edit()).isSameAs(LIMIT);

        assertThatNothingIsWritten();
    }

    @Test
    void shouldWaitWhenTheProviderLimitsTheEditItself() {
        doThrow(LIMIT).when(reader).checkEditLimit(target);

        assertThat(edit()).isSameAs(LIMIT);

        assertThatNothingIsWritten();
    }

    @Test
    void shouldKeepTheNextNoteForLaterWhenTheProviderLimitsTheEditAfterANote() {
        doNothing().doThrow(LIMIT).when(reader).checkEditLimit(target);

        assertThat(edit()).isSameAs(LIMIT);

        verify(transactions).fenceEdit(anyLong(), any(), any(), eq(first.getId()), any());
        verify(transactions, never()).fenceEdit(anyLong(), any(), any(), eq(second.getId()), any());
        verify(transactions, never()).withholdCopies(anyLong(), any(), any(), anyList(), any());
    }

    @Test
    void shouldKeepANoteForLaterWhenTheProviderLimitsItsChange() {
        when(writer.editOwn(eq(target), anyList())).thenReturn(List.of(CopyUpdateReceipt.limited(first.getId())));

        assertThat(edit()).isNotNull();

        verify(transactions).editLimited(WORKSPACE, edit, owner, first.getId());
        verify(transactions, never()).unconfirmed(anyLong(), any(), any(), any(), any());
        verify(transactions, never()).fenceEdit(anyLong(), any(), any(), eq(second.getId()), any());
    }

    @Test
    void shouldKeepBothNotesForLaterWhenSomebodyChangesTheDevelopersPlaceNow() {
        when(transactions.fenceEdit(anyLong(), any(), any(), any(), any())).thenThrow(new FirstWrite.DeveloperBusy());

        assertThat(edit()).isNull();

        verify(transactions, times(FirstWrite.TRIES)).fenceEdit(anyLong(), any(), any(), eq(first.getId()), any());
        verify(transactions, never()).fenceEdit(anyLong(), any(), any(), eq(second.getId()), any());
        verify(transactions, never()).withholdCopies(anyLong(), any(), any(), anyList(), any());
        verify(writer, never()).editOwn(any(), anyList());
    }

    @Test
    void shouldGoOnWithTheNoteThatWaited() {
        first = note(edit, 1, FeedbackCopyState.POSTED);

        assertThat(edit()).isNull();

        verify(transactions, never()).fenceEdit(anyLong(), any(), any(), eq(first.getId()), any());
        verify(transactions).fenceEdit(anyLong(), any(), any(), eq(second.getId()), any());
        verify(writer, times(1)).editOwn(any(), anyList());
    }

    /** The write can be on the provider, so the limit must not spend the attempts of its readback. */
    @Test
    void shouldWaitWhenTheProviderLimitsTheReadbackOfAStartedNote() {
        first = note(edit, 1, FeedbackCopyState.WRITE_STARTED);
        when(reader.read(eq(target), anyList()))
                .thenThrow(LIMIT)
                .thenAnswer(call -> List.of(new CopyReadback(
                        second.getId(), CopyReadback.Status.FOUND, "words", "words", ANCHOR, false, false)));

        assertThat(edit()).isSameAs(LIMIT);

        verify(transactions, never()).absent(anyLong(), any(), any(), any(), any());
        assertThatNothingIsWritten();
    }

    @Test
    void shouldLeaveAnEditUnconfirmedWhenTheProviderLimitsTheReadAfterIt() {
        when(reader.read(eq(target), anyList()))
                .thenAnswer(call -> List.of(new CopyReadback(
                        first.getId(), CopyReadback.Status.FOUND, "words", "words", ANCHOR, false, false)))
                .thenThrow(LIMIT);

        assertThat(edit()).isSameAs(LIMIT);

        verify(transactions)
                .unconfirmed(WORKSPACE, edit, owner, first.getId(), "The provider did not confirm the corrected copy.");
    }

    /** A comment that is gone would otherwise withhold the edit as unconfirmed delivery, which is not why it stops. */
    @Test
    void shouldStopBeforeTheReadWhenTheLineageIsClosed() {
        when(visibility.closedToEdits(WORKSPACE, previous)).thenReturn(true);

        assertThat(edit()).isNull();

        verify(reader, never()).read(any(), anyList());
        assertWithheld(first, FeedbackStopReason.LINEAGE_CLOSED);
        assertWithheld(second, FeedbackStopReason.LINEAGE_CLOSED);
    }

    @Test
    void shouldCheckTheLineageAgainForEachNote() {
        when(visibility.closedToEdits(WORKSPACE, previous)).thenReturn(false, true);

        assertThat(edit()).isNull();

        verify(transactions).fenceEdit(anyLong(), any(), any(), eq(first.getId()), any());
        verify(reader, times(2)).read(any(), anyList());
        assertWithheld(second, FeedbackStopReason.LINEAGE_CLOSED);
        verify(writer, times(1)).editOwn(any(), anyList());
    }

    /** The cutoff passes while the provider is read, and the note is gone. No edit follows because the lineage closed. */
    @Test
    void shouldNameTheClosedLineageWhenTheCutoffPassesDuringTheRead() {
        when(visibility.closedToEdits(WORKSPACE, previous)).thenReturn(false, true);
        reads(CopyReadback.refused(first.getId(), CopyReadback.Status.GONE));

        assertThat(edit()).isNull();

        assertWithheld(first, FeedbackStopReason.LINEAGE_CLOSED);
        verify(writer, never()).editOwn(any(), anyList());
    }

    @Test
    void shouldWithholdTheEditOfANoteThatTheProviderShowsAsAnotherOne() {
        var moved = new FeedbackAnchor(ANCHOR.path(), 7, 8, CitationSide.NEW);
        reads(new CopyReadback(first.getId(), CopyReadback.Status.FOUND, "words", "words", moved, false, false));
        assertThat(edit()).isNull();
        assertWithheld(first, FeedbackStopReason.DELIVERY_UNCONFIRMED);

        first = note(edit, 1, FeedbackCopyState.PLANNED);
        reads(CopyReadback.refused(first.getId(), CopyReadback.Status.WRITTEN_BY_ANOTHER_ACCOUNT));
        assertThat(edit()).isNull();
        assertWithheld(first, FeedbackStopReason.WRITTEN_BY_ANOTHER_ACCOUNT);

        verify(transactions, never()).fenceEdit(anyLong(), any(), any(), any(), any());
        verify(writer, never()).editOwn(any(), anyList());
    }

    /** Each read finds {@code shown}. The answer names the first note, so the second one has no proof. */
    private void reads(CopyReadback shown) {
        when(reader.read(eq(target), anyList())).thenAnswer(call -> List.of(shown));
    }

    private void assertWithheld(FeedbackCopy copy, FeedbackStopReason reason) {
        verify(transactions).withholdCopies(WORKSPACE, edit, owner, List.of(copy.getId()), reason);
    }

    private ProviderReply.@Nullable ThrottleException edit() {
        var row = Feedback.builder()
                .id(edit)
                .workspaceId(WORKSPACE)
                .developerId(2)
                .composition(JsonNodeFactory.instance.objectNode().put("editOf", previous.toString()))
                .build();
        return new FeedbackOwnCopyEditor(
                        copies,
                        feedback,
                        List.of(reader),
                        List.of(),
                        List.of(writer),
                        transactions,
                        visibility,
                        Clock.systemUTC())
                .edit(
                        new FeedbackSendTransactions.Attempt(row, FeedbackSendAction.EDIT, List.of(first, second), 1),
                        target,
                        owner,
                        new FirstWrite(owner));
    }

    private void assertThatNothingIsWritten() {
        verify(transactions, never()).fenceEdit(anyLong(), any(), any(), any(), any());
        verify(transactions, never()).withholdCopies(anyLong(), any(), any(), anyList(), any());
        verify(writer, never()).editOwn(any(), anyList());
    }

    private static FeedbackCopy note(UUID feedbackId, int position, FeedbackCopyState state) {
        var id = UUID.randomUUID();
        return FeedbackCopy.builder()
                .id(id)
                .workspaceId(WORKSPACE)
                .feedbackId(feedbackId)
                .kind(FeedbackCopyKind.LINE_NOTE)
                .position(position)
                .body("Name the failure you catch.")
                .path("src/App.java")
                .startLine(8)
                .endLine(8)
                .side(CitationSide.NEW)
                .state(state)
                .externalRef(state == FeedbackCopyState.POSTED ? "gid://gitlab/DiffNote/" + position : null)
                .writeKey(id.toString())
                .writeMarker(FeedbackTestMarkers.copyMarker(id))
                .build();
    }
}
