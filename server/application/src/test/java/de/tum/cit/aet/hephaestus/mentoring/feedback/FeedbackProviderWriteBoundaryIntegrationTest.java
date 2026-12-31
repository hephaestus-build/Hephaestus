package de.tum.cit.aet.hephaestus.mentoring.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataService;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.actions.action.ActionTestSupport;
import de.tum.cit.aet.hephaestus.actions.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.mentoring.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import java.sql.SQLTransientConnectionException;
import java.util.ArrayList;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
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
}
