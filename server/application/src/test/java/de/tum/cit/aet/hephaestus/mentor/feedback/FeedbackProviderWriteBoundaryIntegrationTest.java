package de.tum.cit.aet.hephaestus.mentor.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataService;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.delivery.action.ActionTestSupport;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackSendAction;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.testconfig.FeedbackTestMarkers;
import de.tum.cit.aet.hephaestus.work.evidence.CitationSide;
import java.sql.SQLTransientConnectionException;
import java.util.ArrayList;
import java.util.Random;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.support.TransactionTemplate;

@Tag("integration")
class FeedbackProviderWriteBoundaryIntegrationTest extends AbstractFeedbackDeliveryIntegrationTest {
    @Autowired
    PersonDataService personData;

    @Autowired
    Removals removals;

    private void assertUnlocked(WriteObservation observation) {
        assertThat(observation.calls).isEqualTo(1);
        assertThat(observation.identities).isPositive();
        assertThat(observation.problems).isEmpty();
    }

    /** The probe must see what it claims to: a fence that is held shows both locks. */
    @Test
    void shouldSeeTheRecipientLockedWhileAFenceHoldsIt() {
        var observation = new WriteObservation();
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            assertThat(removals.holdForAccount(developerId, Removals.AccountWrite.CONTENT))
                    .isTrue();
            observation.observe();
        });
        assertThat(observation.problems)
                .contains("a transaction is active", "the account row is locked", "an identity lock is held");
    }

    @Test
    void shouldPostASummaryWithNoTransactionAndTheRecipientUnlocked() {
        prepare(false);
        var observation = observeNextWrite();
        sender.send(workspace.getId(), feedbackId);
        assertUnlocked(observation);
        assertThat(provider.summaryCreates).isEqualTo(1);
    }

    @Test
    void shouldPostAPackageWithNoTransactionAndTheRecipientUnlocked() {
        prepare(true);
        var observation = observeNextWrite();
        sender.send(workspace.getId(), feedbackId);
        assertUnlocked(observation);
        assertThat(provider.summaryCreates).isEqualTo(1);
        assertThat(provider.noteCreates).isEqualTo(1);
    }

    @Test
    void shouldRemoveACopyWithNoTransactionAndTheRecipientUnlocked() {
        prepare(true);
        sender.send(workspace.getId(), feedbackId);
        withdraw();
        var observation = observeNextWrite();
        newSender().send(workspace.getId(), feedbackId);
        assertUnlocked(observation);
        assertThat(provider.retracted).hasSize(1);
    }

    @Test
    void shouldRestoreACopyWithNoTransactionAndTheRecipientUnlocked() {
        prepare(true);
        sender.send(workspace.getId(), feedbackId);
        withdraw();
        newSender().send(workspace.getId(), feedbackId);
        restore();
        var observation = observeNextWrite();
        newSender().send(workspace.getId(), feedbackId);
        assertUnlocked(observation);
        assertThat(provider.restored).hasSize(1);
    }

    /**
     * A deletion that meets the person's own feedback while its provider write is in flight is admitted and waits for
     * an administrator. It erases nothing, so the receipt is recorded after the write.
     */
    @Test
    void shouldAdmitAnErasureDuringTheProviderCallAndRecordTheReceiptAfter() {
        prepare(false);
        var outcomes = new ArrayList<String>();
        provider.duringWrite = () -> {
            try {
                personData.eraseForAccount(developerId);
                outcomes.add("completed");
            } catch (RuntimeException stopped) {
                outcomes.add(stopped.getClass().getSimpleName() + " " + stopped.getMessage());
            }
        };
        sender.send(workspace.getId(), feedbackId);
        assertThat(outcomes).containsExactly("IllegalStateException Account erasure has not completed");
        assertThat(jdbc.queryForMap(
                        "SELECT state,failure_code FROM person_data_request WHERE (scope_json::jsonb)->>'accountId'=?",
                        Long.toString(developerId)))
                .containsEntry("state", "FAILED")
                .containsEntry("failure_code", "EXTERNAL_COPIES_REQUIRE_REMOVAL");
        assertThat(jdbc.queryForObject("SELECT status FROM account WHERE id = ?", String.class, developerId))
                .isEqualTo("DELETING");
        assertThat(children().getFirst().getState()).isEqualTo(FeedbackCopyState.POSTED);
        assertThat(children().getFirst().getExternalRef()).isNotNull();
        assertThat(current().getState()).isEqualTo(FeedbackState.DELIVERED);
    }

    @Test
    void shouldCallNoProviderWhenTheRecipientIsRefusedBeforeTheFence() {
        prepare(true);
        jdbc.update("UPDATE account SET status = 'BLOCKED' WHERE id = ?", developerId);
        sender.send(workspace.getId(), feedbackId);
        assertThat(provider.summaryCreates).isZero();
        assertThat(provider.noteCreates).isZero();
        assertThat(children()).allSatisfy(copy -> {
            assertThat(copy.getState()).isNotEqualTo(FeedbackCopyState.WRITE_STARTED);
            assertThat(copy.getWriteStartedAt()).isNull();
        });
        assertThat(current().getStopReason()).isEqualTo(FeedbackStopReason.PERSON_SUPPRESSED);
    }

    static RuntimeException[] shortDatabaseOutages() {
        return new RuntimeException[] {
            new CannotCreateTransactionException("no connection", new SQLTransientConnectionException()),
            new CannotAcquireLockException("lock timeout")
        };
    }

    @ParameterizedTest
    @MethodSource("shortDatabaseOutages")
    void shouldPostOnceWhenTheDatabaseAnswersAgainAfterTheFirstFence(RuntimeException outage) {
        prepare(false);
        when(gate.hold(any())).thenThrow(outage).thenReturn(true);

        sender.send(workspace.getId(), feedbackId);
        assertThat(provider.summaryCreates).isZero();
        assertThat(children()).allSatisfy(copy -> {
            assertThat(copy.getState()).isEqualTo(FeedbackCopyState.PLANNED);
            assertThat(copy.getWriteStartedAt()).isNull();
        });

        ActionTestSupport.due(jdbc, executionLane(feedbackId));
        sender.send(workspace.getId(), feedbackId);
        assertThat(provider.summaryCreates).isEqualTo(1);
        assertThat(current().getState()).isEqualTo(FeedbackState.DELIVERED);
    }

    @Test
    void shouldDropASuccessfulResponseThatArrivesAfterItsLeaseMovedOn() {
        prepare(false);
        provider.duringWrite = this::expireClaim;
        sender.send(workspace.getId(), feedbackId);
        assertThat(provider.summaryCreates).isEqualTo(1);
        assertThat(children().getFirst().getState()).isEqualTo(FeedbackCopyState.WRITE_STARTED);
        newSender().send(workspace.getId(), feedbackId);
        assertThat(provider.summaryCreates).isEqualTo(1);
        assertThat(children().getFirst().getState()).isEqualTo(FeedbackCopyState.POSTED);
    }

    /**
     * A send writes copies in position order, whatever order their ids sort in: the ids are hashes and the claim locks
     * the rows in id order. A withdrawal that lands during the first write must therefore spare the same copy in both
     * orders.
     */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldRestoreCopiesInPositionOrderWhateverTheirIdOrderWhenAWithdrawalLandsDuringTheFirstWrite(
            boolean summaryIdSortsFirst) {
        var random = new Random();
        var low = new UUID(0x1000000000000000L | (random.nextLong() & 0x0FFFFFFFFFFFFFFFL), random.nextLong());
        var high = new UUID(0x7000000000000000L | (random.nextLong() & 0x0FFFFFFFFFFFFFFFL), random.nextLong());
        UUID summaryId = summaryIdSortsFirst ? low : high, noteId = summaryIdSortsFirst ? high : low;
        var piece = piece(FeedbackDestination.ON_WORK, FeedbackState.DELIVERED, AT);
        retractedCopy(piece, summaryId, FeedbackCopyKind.SUMMARY, 0);
        retractedCopy(piece, noteId, FeedbackCopyKind.LINE_NOTE, 1);
        provider.physical.put(summaryId, "This feedback was withdrawn.");
        provider.physical.put(noteId, "This feedback was withdrawn.");
        queueSend(piece.getId(), FeedbackSendAction.RETRACT);
        provider.duringWrite = () -> EarlierDecisions.withdraw(context, workspace.getId(), piece.getId(), developerId);
        sender.send(workspace.getId(), piece.getId());
        // The summary has position 0: it is the first write, the withdrawal then spares the note.
        assertThat(provider.corrected).containsExactly(summaryId);
        assertThat(provider.restored).isEmpty();
        assertThat(copy(summaryId).getState()).isEqualTo(FeedbackCopyState.POSTED);
        assertThat(copy(noteId).getState()).isEqualTo(FeedbackCopyState.RETRACTED);
        assertThat(provider.physical.get(summaryId)).isEqualTo(piece.getBody());
        // The send that ended after the withdrawal queued the correction of the copy it had just restored.
        ActionTestSupport.due(jdbc, executionLane(piece.getId()));
        sender.send(workspace.getId(), piece.getId());
        assertThat(provider.corrected).containsExactly(summaryId, summaryId);
        assertThat(copy(summaryId).getState()).isEqualTo(FeedbackCopyState.RETRACTED);
        assertThat(copy(noteId).getState()).isEqualTo(FeedbackCopyState.RETRACTED);
        assertThat(provider.physical.get(summaryId)).isEqualTo("This feedback was withdrawn.");
    }

    private void retractedCopy(Feedback piece, UUID id, FeedbackCopyKind kind, int position) {
        boolean note = kind == FeedbackCopyKind.LINE_NOTE;
        copies.saveAndFlush(FeedbackCopy.builder()
                .id(id)
                .workspaceId(workspace.getId())
                .feedbackId(piece.getId())
                .kind(kind)
                .position(position)
                .state(FeedbackCopyState.RETRACTED)
                .body(note ? "Cover the failure case." : null)
                .path(note ? "src/A.java" : null)
                .startLine(note ? 10 : null)
                .endLine(note ? 12 : null)
                .side(note ? CitationSide.OLD : null)
                .writeKey(id.toString())
                .writeMarker(FeedbackTestMarkers.copyMarker(id))
                .writeStartedAt(AT)
                .externalRef(id.toString())
                .postedAt(AT)
                .createdAt(AT)
                .build());
    }

    private FeedbackCopy copy(UUID id) {
        return copies.findById(id).orElseThrow();
    }

    @Test
    void shouldCreateNothingWhenARestoreMeetsACopyThatTheProviderNoLongerHolds() {
        prepare(true);
        sender.send(workspace.getId(), feedbackId);
        withdraw();
        newSender().send(workspace.getId(), feedbackId);
        restore();
        provider.duringWrite = provider.physical::clear;
        newSender().send(workspace.getId(), feedbackId);
        assertThat(provider.physical).isEmpty();
        assertThat(provider.summaryCreates).isEqualTo(1);
        assertThat(provider.noteCreates).isEqualTo(1);
        assertThat(children()).allSatisfy(copy -> assertThat(copy.getState()).isEqualTo(FeedbackCopyState.RETRACTED));
    }
}
