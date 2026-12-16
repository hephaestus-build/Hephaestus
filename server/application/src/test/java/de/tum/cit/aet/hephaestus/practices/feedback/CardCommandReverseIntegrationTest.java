package de.tum.cit.aet.hephaestus.practices.feedback;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.practices.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackDecisionAction;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Each reverse pair of the card's commands (CARD-COMMANDS § 4.3, § 12). */
class CardCommandReverseIntegrationTest extends AbstractCardCommandIntegrationTest {

    /** The person's own withdrawal takes main's restore path, so the same copies come back in place (G15). */
    @Test
    void shouldPostTheSameCopiesAgainWhenThePersonUndoesTheirWithdrawal() {
        var page = withdrawn();
        List<String> withdrawnCopies = receipts();
        var card = card(page);
        assertThat(card.path("copyState").asString()).isEqualTo("WITHDRAWN");
        assertThat(card.path("allowedCommands").get(0).asString()).isEqualTo("POST_EXACT");
        UUID operationId = UUID.randomUUID();

        accepted(send(page, operationId, card.path("revision").asString(), "POST_EXACT"));

        var decision = decisions
                .findByWorkspaceIdAndFeedbackIdOrderByDecidedAtDescIdDesc(workspace.getId(), feedbackId)
                .getFirst();
        assertThat(decision.getAction()).isEqualTo(FeedbackDecisionAction.RESTORE);
        assertThat(decision.getActorAccountId()).isEqualTo(developerId);

        run();

        assertThat(command(page, operationId).path("state").asString()).isEqualTo("DONE");
        assertThat(children()).allSatisfy(copy -> assertThat(copy.getState()).isEqualTo(FeedbackCopyState.POSTED));
        assertThat(receipts()).isEqualTo(withdrawnCopies);
        assertThat(provider.summaryCreates).isOne();
        var posted = card(page);
        assertThat(posted.path("copyState").asString()).isEqualTo("POSTED");
        assertThat(posted.path("allowedCommands").get(0).asString()).isEqualTo("WITHDRAW");
    }

    @Test
    void shouldWithdrawTheCopyThatThePersonPostedExactly() {
        var page = missed();
        accepted(send(page, UUID.randomUUID(), card(page).path("revision").asString(), "POST_EXACT"));
        run();
        var posted = card(page);
        assertThat(posted.path("copyState").asString()).isEqualTo("POSTED");
        UUID operationId = UUID.randomUUID();

        accepted(send(page, operationId, posted.path("revision").asString(), "WITHDRAW"));
        run();

        assertThat(command(page, operationId).path("state").asString()).isEqualTo("DONE");
        assertThat(children()).allSatisfy(copy -> assertThat(copy.getState()).isEqualTo(FeedbackCopyState.RETRACTED));
        var card = card(page);
        assertThat(card.path("copyState").asString()).isEqualTo("WITHDRAWN");
        assertThat(card.path("withdrawnBy").asString()).isEqualTo("PERSON");
    }

    /** Each copy with the provider's reference to it, in position order. */
    private List<String> receipts() {
        return children().stream()
                .map(copy -> copy.getId() + "=" + copy.getExternalRef())
                .toList();
    }
}
