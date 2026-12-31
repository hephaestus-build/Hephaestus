package de.tum.cit.aet.hephaestus.mentoring.feedback;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataService;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.actions.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import java.util.ArrayList;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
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
