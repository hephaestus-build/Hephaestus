package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.context.commands.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataService;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.FeedbackState;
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

    private void assertUnlocked(WriteCheck check) {
        assertThat(check.calls).isEqualTo(1);
        assertThat(check.identities).isPositive();
        assertThat(check.problems).isEmpty();
    }

    /** The probe must see what it claims to: a fence that is held shows both locks. */
    @Test
    void shouldSeeTheRecipientLockedWhileAFenceHoldsIt() {
        var check = new WriteCheck();
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            assertThat(removals.holdForAccount(developerId, Removals.AccountWrite.CONTENT))
                    .isTrue();
            check.observe();
        });
        assertThat(check.problems)
                .contains("a transaction is active", "the account row is locked", "an identity lock is held");
    }

    @Test
    void shouldRemoveACopyWithNoTransactionAndTheRecipientUnlocked() {
        prepare(true);
        sender.send(workspace.getId(), feedbackId);
        withdraw();
        var check = observeNextWrite();
        newSender().send(workspace.getId(), feedbackId);
        assertUnlocked(check);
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
