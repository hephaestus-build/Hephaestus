package de.tum.cit.aet.hephaestus.mentor.feedback;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackDecisionAction;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackSendAction;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackSendState;
import de.tum.cit.aet.hephaestus.mentor.feedback.command.CardCommandKind;
import de.tum.cit.aet.hephaestus.mentor.feedback.decision.FeedbackDecision;
import de.tum.cit.aet.hephaestus.mentor.feedback.dto.FeedbackCardCopyState;
import de.tum.cit.aet.hephaestus.mentor.feedback.dto.FeedbackCardDTO.CopyNoteDTO;
import de.tum.cit.aet.hephaestus.mentor.feedback.dto.FeedbackCardDTO.CopyWordsDTO;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackIds;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.work.evidence.CitationSide;
import de.tum.cit.aet.hephaestus.workspaces.spi.FeedbackDestination;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * What the rows of one copy decide about its card: the state, the command and the words (CARD-COMMANDS § 3.4, § 4.3 and
 * § 11 G1 to G25). {@link CardReadStatesIntegrationTest} reads one real card for each state but {@code UPDATED_LATER},
 * which {@link CardOfReplacedFeedbackIntegrationTest} reads.
 */
@Tag("unit")
class FeedbackCardFactsTest {

    private static final String WORDS = "Add a focused regression test.";
    private static final Instant AT = Instant.parse("2026-12-01T10:00:00Z");
    private static final Instant QUEUED = AT.plusSeconds(90);
    private static final UUID COPY = UUID.randomUUID();
    private static final long WORKSPACE = 1;
    private static final long PERSON = 7;
    private static final long ADMIN = 8;

    private final List<FeedbackCopy> copies = new ArrayList<>();
    private final List<FeedbackDecision> newestFirst = new ArrayList<>();
    private final Set<UUID> onIncorrectResults = new HashSet<>();
    private @Nullable FeedbackSend send;

    @Test
    void shouldReadStagedWithoutADeadlineWhenTheSendHasNone() {
        var row = row(FeedbackState.READY, null);
        copy(FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.PLANNED);

        assertThat(status(row)).isEqualTo(FeedbackCardFacts.Status.of(FeedbackCardCopyState.STAGED));
    }

    /** A finished send keeps no deadline for the card (F7). */
    @Test
    void shouldReadStagedWithoutTheDeadlineOfAFinishedSend() {
        var row = row(FeedbackState.READY, null);
        copy(FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.PLANNED);
        Instant deadline = AT.plus(Duration.ofHours(2));
        send = send(FeedbackSendState.PENDING, deadline);
        assertThat(status(row)).isEqualTo(FeedbackCardFacts.Status.timed(FeedbackCardCopyState.STAGED, deadline));

        send = send(FeedbackSendState.DONE, deadline);

        assertThat(status(row)).isEqualTo(FeedbackCardFacts.Status.of(FeedbackCardCopyState.STAGED));
    }

    /** A ready copy whose write started posts, from its earliest write (F7). */
    @Test
    void shouldReadPostingFromTheEarliestWriteOfAReadyCopy() {
        var row = row(FeedbackState.READY, null);
        copies.add(note(FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.WRITE_STARTED)
                .writeStartedAt(AT.plusSeconds(60))
                .build());
        copy(FeedbackCopyKind.LINE_NOTE, 1, FeedbackCopyState.WRITE_STARTED);

        assertThat(status(row)).isEqualTo(FeedbackCardFacts.Status.timed(FeedbackCardCopyState.POSTING, AT));
    }

    /** A finished send is not a running one (F7): an unconfirmed copy then reads back failed. */
    @Test
    void shouldReadReadbackFailedAfterTheSendFinished() {
        var row = row(FeedbackState.UNCONFIRMED, FeedbackStopReason.DELIVERY_UNCONFIRMED);
        copy(FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.WRITE_STARTED);
        send = send(FeedbackSendState.PENDING, null);
        assertThat(status(row)).isEqualTo(FeedbackCardFacts.Status.timed(FeedbackCardCopyState.POSTING, AT));

        send = send(FeedbackSendState.DONE, null);

        assertThat(status(row)).isEqualTo(FeedbackCardFacts.Status.timed(FeedbackCardCopyState.READBACK_FAILED, AT));
    }

    /** The summary is known, so it decides the card, also after a mark took it off the work. */
    @ParameterizedTest
    @CsvSource({"POSTED, POSTED", "RETRACTED, NONE"})
    void shouldReadTheKnownCommentBesideOneThatNoReadFound(FeedbackCopyState known, FeedbackCardCopyState expected) {
        var row = row(FeedbackState.UNCONFIRMED, FeedbackStopReason.DELIVERY_UNCONFIRMED);
        copy(FeedbackCopyKind.SUMMARY, 0, known);
        copy(FeedbackCopyKind.LINE_NOTE, 1, FeedbackCopyState.WRITE_STARTED);
        assertThat(status(row)).isEqualTo(FeedbackCardFacts.Status.timed(FeedbackCardCopyState.READBACK_FAILED, AT));

        copies.removeLast();
        copies.add(note(FeedbackCopyKind.LINE_NOTE, 1, FeedbackCopyState.FAILED)
                .readback(FeedbackCopyReadback.ABSENT)
                .build());

        assertThat(status(row)).isEqualTo(FeedbackCardFacts.Status.of(expected));
    }

    /** The provider refused the write of an edit, and the send waits to try it again. */
    @Test
    void shouldReadStagedWhileAnUnconfirmedCopyHasNoStartedWrite() {
        var row = row(FeedbackState.UNCONFIRMED, FeedbackStopReason.DELIVERY_UNCONFIRMED);
        copy(FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.PLANNED);

        assertThat(status(row)).isEqualTo(FeedbackCardFacts.Status.of(FeedbackCardCopyState.STAGED));
    }

    @Test
    void shouldReadPostedWhileAWithdrawnCopyIsStillOnTheWork() {
        var row = row(FeedbackState.DELIVERED, null);
        withdraw(AT.plusSeconds(60), ADMIN);
        copies.add(note(FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.POSTED)
                .readback(FeedbackCopyReadback.TRANSIENT)
                .lastError(" Provider correction is not confirmed.")
                .build());

        // The retraction left the copy, so the person can withdraw it; whose withdrawal it was stays hidden (G22).
        assertThat(status(row)).isEqualTo(FeedbackCardFacts.Status.of(FeedbackCardCopyState.POSTED));
        assertThat(allowed(row)).containsExactly(CardCommandKind.WITHDRAW);
    }

    /** The removal can succeed once the workspace uses the account that wrote the copy again. */
    @Test
    void shouldOfferTheWithdrawalAgainForACopyOfAnotherAccount() {
        var row = row(FeedbackState.DELIVERED, null);
        withdraw(AT.plusSeconds(60), PERSON);
        copies.add(note(FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.POSTED)
                .stopReason(FeedbackStopReason.WRITTEN_BY_ANOTHER_ACCOUNT)
                .lastError("Another account than the current one wrote the posted copy.")
                .build());

        assertThat(status(row)).isEqualTo(FeedbackCardFacts.Status.of(FeedbackCardCopyState.POSTED));
        assertThat(allowed(row)).containsExactly(CardCommandKind.WITHDRAW);
    }

    /** A restore without an answer can have put the words back before the person withdrew them again. */
    @Test
    void shouldReadPostedWhileTheRestoreOfAWithdrawnCopyIsUnconfirmed() {
        var row = row(FeedbackState.DELIVERED, null);
        withdraw(AT.plusSeconds(60), PERSON);
        copies.add(note(FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.RETRACTED)
                .readback(FeedbackCopyReadback.TRANSIENT)
                .lastError(" Provider correction is not confirmed.")
                .build());

        assertThat(status(row)).isEqualTo(FeedbackCardFacts.Status.of(FeedbackCardCopyState.POSTED));
        assertThat(facts().onWork(row)).hasSize(1);
        assertThat(allowed(row)).containsExactly(CardCommandKind.WITHDRAW);
    }

    /** A removal that no retry can make, such as one that the provider cannot make, is not offered again (G22). */
    @Test
    void shouldOfferNoWithdrawalAgainWhenTheRemovalCannotSucceed() {
        var row = row(FeedbackState.DELIVERED, null);
        withdraw(AT.plusSeconds(60), PERSON);
        copies.add(note(FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.POSTED)
                .lastError("This provider cannot correct the posted copy.")
                .build());

        assertThat(status(row)).isEqualTo(FeedbackCardFacts.Status.of(FeedbackCardCopyState.POSTED));
        assertThat(allowed(row)).isEmpty();
    }

    /** A posted copy without a receipt has nothing that a retraction can find, so it is not offered again (G22). */
    @Test
    void shouldOfferNoWithdrawalAgainForAPostedCopyWithoutAReceipt() {
        var row = row(FeedbackState.DELIVERED, null);
        withdraw(AT.plusSeconds(60), PERSON);
        copies.add(note(FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.POSTED)
                .externalRef(null)
                .readback(FeedbackCopyReadback.TRANSIENT)
                .lastError("Provider correction is not confirmed.")
                .build());

        assertThat(status(row)).isEqualTo(FeedbackCardFacts.Status.of(FeedbackCardCopyState.POSTED));
        assertThat(allowed(row)).isEmpty();
    }

    /** The person's withdrawal stays as the person saw it after an admin's later one, with nothing to undo (G25). */
    @Test
    void shouldKeepThePersonsWithdrawalWhenAnAdminWithdrawsLater() {
        var row = row(FeedbackState.DELIVERED, null);
        copy(FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.RETRACTED);
        withdraw(AT.plusSeconds(60), PERSON);
        assertThat(allowed(row)).containsExactly(CardCommandKind.POST_EXACT);

        withdraw(AT.plusSeconds(120), ADMIN);

        assertThat(status(row)).isEqualTo(withdrawnAt(AT.plusSeconds(60)));
        assertThat(allowed(row)).isEmpty();
    }

    /** Once the person posted the copy again, an admin's later withdrawal is the admin's alone (G25). */
    @Test
    void shouldReadNoneWhenAnAdminWithdrawsAfterThePersonPostedAgain() {
        var row = row(FeedbackState.DELIVERED, null);
        copy(FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.RETRACTED);
        withdraw(AT.plusSeconds(60), PERSON);
        decide(FeedbackDecisionAction.RESTORE, AT.plusSeconds(120), PERSON);
        withdraw(AT.plusSeconds(180), ADMIN);

        assertHidden(row);
    }

    /** An admin's withdrawal before the person's stands under it, so a restore would undo the admin's too (G25). */
    @Test
    void shouldOfferNoPostExactWhenAnAdminWithdrewBeforeThePerson() {
        var row = row(FeedbackState.DELIVERED, null);
        copy(FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.RETRACTED);
        withdraw(AT.plusSeconds(60), ADMIN);
        withdraw(AT.plusSeconds(120), PERSON);

        assertThat(status(row)).isEqualTo(withdrawnAt(AT.plusSeconds(120)));
        assertThat(allowed(row)).isEmpty();
    }

    /** An admin's withdrawal that a restore undid stands under no later one, so the person may undo their own (G25). */
    @Test
    void shouldOfferPostExactWhenAnAdminsWithdrawalWasRestoredBeforeThePersonWithdrew() {
        var row = row(FeedbackState.DELIVERED, null);
        copy(FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.RETRACTED);
        withdraw(AT.plusSeconds(60), ADMIN);
        decide(FeedbackDecisionAction.RESTORE, AT.plusSeconds(120), ADMIN);
        withdraw(AT.plusSeconds(180), PERSON);

        assertThat(status(row)).isEqualTo(withdrawnAt(AT.plusSeconds(180)));
        assertThat(allowed(row)).containsExactly(CardCommandKind.POST_EXACT);
    }

    /** An admin is another account than the person (F1); the card shows neither the decision nor the words. */
    @Test
    void shouldReadNoneWhenAnAdminWithdrewTheCopy() {
        var row = row(FeedbackState.READY, null);
        copy(FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.PLANNED);
        withdraw(AT.plusSeconds(60), ADMIN);

        assertHidden(row);
    }

    /** A restore leaves a copy on a result marked incorrect off the work, so it is not offered for one (G22). */
    @Test
    void shouldOfferNoPostExactWhenTheOnlyRetractedCopyRestsOnAnIncorrectResult() {
        var row = row(FeedbackState.DELIVERED, null);
        onIncorrectResults.add(copy(FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.RETRACTED));
        withdraw(AT.plusSeconds(60), PERSON);

        assertThat(status(row)).isEqualTo(withdrawnAt(AT.plusSeconds(60)));
        assertThat(allowed(row)).isEmpty();
    }

    /** A restore puts back only a retracted copy. A copy whose write is unknown is in the words, not restorable. */
    @Test
    void shouldOfferNoPostExactWithoutARetractedCopy() {
        var row = row(FeedbackState.DELIVERED, null);
        copy(FeedbackCopyKind.LINE_NOTE, 1, FeedbackCopyState.WRITE_STARTED);
        withdraw(AT.plusSeconds(60), PERSON);

        assertThat(status(row)).isEqualTo(withdrawnAt(AT.plusSeconds(60)));
        assertThat(allowed(row)).isEmpty();
    }

    /** A restore that failed for good, such as one of a copy that the provider no longer has, is not offered (G22). */
    @Test
    void shouldOfferNoPostExactWhenTheRestoreCannotSucceed() {
        var row = row(FeedbackState.DELIVERED, null);
        withdraw(AT.plusSeconds(60), PERSON);
        copies.add(note(FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.RETRACTED)
                .lastError("The provider copy no longer exists, so it stays retracted.")
                .build());

        assertThat(status(row)).isEqualTo(withdrawnAt(AT.plusSeconds(60)));
        assertThat(allowed(row)).isEmpty();
    }

    /** A restore that failed for now may still succeed, so it is offered again (G22). */
    @Test
    void shouldOfferPostExactAgainWhenTheRestoreMayStillSucceed() {
        var row = row(FeedbackState.DELIVERED, null);
        withdraw(AT.plusSeconds(60), PERSON);
        decide(FeedbackDecisionAction.RESTORE, AT.plusSeconds(120), PERSON);
        copies.add(note(FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.RETRACTED)
                .readback(FeedbackCopyReadback.TRANSIENT)
                .lastError("Provider correction is not confirmed.")
                .build());

        assertThat(allowed(row)).containsExactly(CardCommandKind.POST_EXACT);
    }

    /** A restore of retracted copies posts while its send runs, since the later of its queue time and decision (G11). */
    @Test
    void shouldReadPostingWhileARestoreOfRetractedCopiesRuns() {
        var row = row(FeedbackState.DELIVERED, null);
        copy(FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.RETRACTED);
        withdraw(AT.plusSeconds(60), PERSON);
        decide(FeedbackDecisionAction.RESTORE, QUEUED.minusSeconds(1), ADMIN);
        send = send(FeedbackSendState.PENDING, null);

        // Not the retracted copy's own first write at AT: the restore states only its own time.
        assertThat(status(row)).isEqualTo(FeedbackCardFacts.Status.timed(FeedbackCardCopyState.POSTING, QUEUED));
    }

    /**
     * The person withdrew, and an admin restored while the retraction's send still ran. No send is queued for the
     * restore, so the card states the restore's own time, not the time that the retraction was queued (G11).
     */
    @Test
    void shouldDateARestoreByItsDecisionWhenAnEarlierSendTakesItOver() {
        var row = row(FeedbackState.DELIVERED, null);
        copy(FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.RETRACTED);
        withdraw(AT.plusSeconds(60), PERSON);
        send = send(FeedbackSendState.PENDING, null);
        Instant restoredAt = QUEUED.plusSeconds(60);
        decide(FeedbackDecisionAction.RESTORE, restoredAt, ADMIN);

        assertThat(status(row)).isEqualTo(FeedbackCardFacts.Status.timed(FeedbackCardCopyState.POSTING, restoredAt));
    }

    /** A send that retracts a copy whose result is marked incorrect restores nothing (G11). */
    @Test
    void shouldReadNoneWhileASendRetractsACopyWhoseResultIsMarkedIncorrect() {
        var row = row(FeedbackState.DELIVERED, null);
        onIncorrectResults.add(copy(FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.RETRACTED));
        send = send(FeedbackSendState.PENDING, null);

        assertHidden(row);
    }

    /** A restore send that ended with the copy still retracted does not post on: the withdrawal stands (F2). */
    @Test
    void shouldReadThePersonsWithdrawalAfterARestoreSendEnded() {
        var row = row(FeedbackState.DELIVERED, null);
        copy(FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.RETRACTED);
        withdraw(AT.plusSeconds(60), PERSON);
        decide(FeedbackDecisionAction.RESTORE, AT.plusSeconds(120), ADMIN);
        send = send(FeedbackSendState.DONE, null);

        assertThat(status(row)).isEqualTo(withdrawnAt(AT.plusSeconds(60)));
    }

    /** After a restore ended with every copy still retracted, the person's withdrawal that it undid stands (F2). */
    @Test
    void shouldReadThePersonsWithdrawalAfterARestorePostedNothing() {
        var row = row(FeedbackState.DELIVERED, null);
        copy(FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.RETRACTED);
        withdraw(AT.plusSeconds(60), PERSON);
        decide(FeedbackDecisionAction.RESTORE, AT.plusSeconds(120), ADMIN);

        assertThat(status(row)).isEqualTo(withdrawnAt(AT.plusSeconds(60)));
    }

    @Test
    void shouldReadNoneAfterARestoreOfAnAdminsWithdrawalPostedNothing() {
        var row = row(FeedbackState.DELIVERED, null);
        copy(FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.RETRACTED);
        withdraw(AT.plusSeconds(60), ADMIN);
        decide(FeedbackDecisionAction.RESTORE, AT.plusSeconds(120), ADMIN);

        assertHidden(row);
    }

    /** Approve first ended: a stored draft that waited for approval, or that an admin rejected, states no copy. */
    @ParameterizedTest
    @EnumSource(
            value = FeedbackState.class,
            names = {"AWAITING_APPROVAL", "REJECTED"})
    void shouldReadNoneForAStoredApprovalState(FeedbackState state) {
        var row = row(state, null);
        copy(FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.WITHHELD);

        assertHidden(row);
    }

    @ParameterizedTest
    @EnumSource(FeedbackStopReason.class)
    void shouldNameOnlyAReasonThatThePersonCanActOn(FeedbackStopReason reason) {
        var row = row(FeedbackState.WITHHELD, reason);
        copy(FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.WITHHELD);

        var expected = switch (reason) {
            case DEADLINE_PASSED -> FeedbackCardFacts.Status.of(FeedbackCardCopyState.DEADLINE_PASSED);
            case NOT_COMPOSED, COMPOSER_WITHHELD, PUBLIC_HISTORY_CHANGED, PUBLIC_DELIVERY_UNRESOLVED ->
                new FeedbackCardFacts.Status(FeedbackCardCopyState.WITHHELD, null, reason.name());
            default -> FeedbackCardFacts.Status.of(FeedbackCardCopyState.NONE);
        };
        assertThat(status(row)).isEqualTo(expected);
    }

    @Test
    void shouldReadDeliveryFailedWhenTheCopyFailed() {
        var row = row(FeedbackState.FAILED, null);
        copy(FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.FAILED);

        assertThat(status(row))
                .isEqualTo(new FeedbackCardFacts.Status(FeedbackCardCopyState.WITHHELD, null, "DELIVERY_FAILED"));
    }

    /** A note that was held back, failed or never sent did not reach the work, so the withdrawn words leave it out (F8). */
    @Test
    void shouldLeaveOutOfTheWithdrawnWordsEveryNoteThatNeverReachedTheWork() {
        var row = row(FeedbackState.DELIVERED, null);
        copy(FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.RETRACTED);
        copy(FeedbackCopyKind.LINE_NOTE, 1, FeedbackCopyState.WITHHELD);
        copy(FeedbackCopyKind.FILE_NOTE, 2, FeedbackCopyState.RETRACTED);
        copy(FeedbackCopyKind.LINE_NOTE, 3, FeedbackCopyState.FAILED);
        copy(FeedbackCopyKind.LINE_NOTE, 4, FeedbackCopyState.PLANNED);

        assertThat(facts().withdrawnWords(row)).isEqualTo(new CopyWordsDTO(WORDS, List.of(fileNote())));
    }

    /** The summary is in the withdrawn words only while its own copy reached the work (F8). */
    @Test
    void shouldLeaveOutOfTheWithdrawnWordsASummaryThatNeverReachedTheWork() {
        var row = row(FeedbackState.DELIVERED, null);
        copy(FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.WITHHELD);
        copy(FeedbackCopyKind.FILE_NOTE, 1, FeedbackCopyState.RETRACTED);

        assertThat(facts().withdrawnWords(row)).isEqualTo(new CopyWordsDTO(null, List.of(fileNote())));
    }

    /** A copy whose write is unknown may be on the work, so the withdrawn words keep it (F8). */
    @Test
    void shouldKeepACopyWhoseWriteIsUnknownInTheWithdrawnWords() {
        var row = row(FeedbackState.DELIVERED, null);
        copy(FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.RETRACTED);
        copy(FeedbackCopyKind.LINE_NOTE, 1, FeedbackCopyState.WRITE_STARTED);

        assertThat(facts().withdrawnWords(row)).isEqualTo(new CopyWordsDTO(WORDS, List.of(lineNote())));
    }

    /** The words show only the copies that {@code POST_EXACT} posts, so a note on an incorrect result is left out. */
    @Test
    void shouldLeaveOutOfTheDeadlinePassedWordsANoteOnAResultMarkedIncorrect() {
        var row = row(FeedbackState.WITHHELD, FeedbackStopReason.DEADLINE_PASSED);
        copy(FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.WITHHELD);
        onIncorrectResults.add(copy(FeedbackCopyKind.LINE_NOTE, 1, FeedbackCopyState.WITHHELD));

        assertThat(facts().missedWords(row)).isEqualTo(new CopyWordsDTO(WORDS, List.of()));
    }

    /** The words of a copy whose notes say everything have no summary, in each state that shows words (G8). */
    @Test
    void shouldLeaveOutTheSummaryOfWordsWithoutOne() {
        var row = rowOf(FeedbackState.WITHHELD, FeedbackStopReason.DEADLINE_PASSED)
                .body(null)
                .build();
        var notesOnly = new CopyWordsDTO(null, List.of(lineNote()));

        copy(FeedbackCopyKind.LINE_NOTE, 0, FeedbackCopyState.PLANNED);
        assertThat(facts().words(row)).as("staged").isEqualTo(notesOnly);

        copies.clear();
        copy(FeedbackCopyKind.LINE_NOTE, 0, FeedbackCopyState.RETRACTED);
        assertThat(facts().withdrawnWords(row)).as("withdrawn").isEqualTo(notesOnly);

        copies.clear();
        copy(FeedbackCopyKind.LINE_NOTE, 0, FeedbackCopyState.WITHHELD);
        assertThat(facts().missedWords(row)).as("deadline passed").isEqualTo(notesOnly);
    }

    private void assertHidden(Feedback row) {
        assertThat(status(row)).isEqualTo(FeedbackCardFacts.Status.of(FeedbackCardCopyState.NONE));
        assertThat(allowed(row)).isEmpty();
    }

    private static FeedbackCardFacts.Status withdrawnAt(Instant at) {
        return FeedbackCardFacts.Status.timed(FeedbackCardCopyState.WITHDRAWN, at);
    }

    private static CopyNoteDTO lineNote() {
        return new CopyNoteDTO.LineNote("LINE_NOTE", "src/A.java", 3, 4, CitationSide.NEW, "Cover this branch.");
    }

    private static CopyNoteDTO fileNote() {
        return new CopyNoteDTO.FileNote("FILE_NOTE", "src/A.java", "Cover this file.");
    }

    private FeedbackCardFacts.Status status(Feedback row) {
        return facts().status(row, PERSON);
    }

    /** What the card with these words offers while no command is open and no newer copy took the lane. */
    private List<CardCommandKind> allowed(Feedback row) {
        return facts().offered(status(row).state(), row, false, PERSON, () -> false);
    }

    private FeedbackCardFacts facts() {
        boolean withdrawn =
                !newestFirst.isEmpty() && newestFirst.getFirst().getAction() == FeedbackDecisionAction.WITHDRAW;
        return new FeedbackCardFacts(
                Map.of(COPY, List.copyOf(copies)),
                Map.of(),
                Map.of(COPY, List.copyOf(newestFirst)),
                withdrawn ? Set.of(COPY) : Set.of(),
                Set.copyOf(onIncorrectResults),
                send == null ? Map.of() : Map.of(COPY, send),
                Map.of(),
                Set.of());
    }

    private static Feedback row(FeedbackState state, @Nullable FeedbackStopReason reason) {
        return rowOf(state, reason).build();
    }

    private static Feedback.FeedbackBuilder rowOf(FeedbackState state, @Nullable FeedbackStopReason reason) {
        return Feedback.builder()
                .id(COPY)
                .workspaceId(WORKSPACE)
                .reviewId(UUID.randomUUID())
                .developerId(PERSON)
                .destination(FeedbackDestination.ON_WORK)
                .state(state)
                .stopReason(reason)
                .body(WORDS)
                .createdAt(AT);
    }

    private UUID copy(FeedbackCopyKind kind, int position, FeedbackCopyState state) {
        var copy = note(kind, position, state).build();
        copies.add(copy);
        return copy.getId();
    }

    private static FeedbackCopy.FeedbackCopyBuilder note(FeedbackCopyKind kind, int position, FeedbackCopyState state) {
        UUID id = FeedbackIds.copy(COPY, kind, position);
        boolean fenced = state != FeedbackCopyState.PLANNED && state != FeedbackCopyState.WITHHELD;
        boolean shown = state == FeedbackCopyState.POSTED || state == FeedbackCopyState.RETRACTED;
        var copy = FeedbackCopy.builder()
                .id(id)
                .workspaceId(WORKSPACE)
                .feedbackId(COPY)
                .kind(kind)
                .position(position)
                .state(state)
                .stopReason(state == FeedbackCopyState.WITHHELD ? FeedbackStopReason.DEADLINE_PASSED : null)
                .writeStartedAt(fenced ? AT : null)
                .externalRef(shown ? "copy-" + id : null)
                .postedAt(shown ? AT : null)
                .createdAt(AT);
        return switch (kind) {
            case LINE_NOTE ->
                copy.body("Cover this branch.")
                        .path("src/A.java")
                        .startLine(3)
                        .endLine(4)
                        .side(CitationSide.NEW);
            case FILE_NOTE -> copy.body("Cover this file.").path("src/A.java");
            case SUMMARY, CHAT_TURN -> copy;
        };
    }

    private static FeedbackSend send(FeedbackSendState state, @Nullable Instant expiresAt) {
        return new FeedbackSend(
                COPY, WORKSPACE, FeedbackSendAction.RETRACT, state, 0, QUEUED, null, expiresAt, QUEUED, QUEUED);
    }

    private void withdraw(Instant decidedAt, long actor) {
        decide(FeedbackDecisionAction.WITHDRAW, decidedAt, actor);
    }

    private void decide(FeedbackDecisionAction action, Instant decidedAt, long actor) {
        newestFirst.addFirst(FeedbackDecision.builder()
                .id(UUID.randomUUID())
                .workspaceId(WORKSPACE)
                .feedbackId(COPY)
                .action(action)
                .actorAccountId(actor)
                .decidedAt(decidedAt)
                .build());
    }
}
