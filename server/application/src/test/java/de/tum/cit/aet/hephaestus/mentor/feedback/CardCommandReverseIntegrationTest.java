package de.tum.cit.aet.hephaestus.mentor.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.spi.HistoryCustodyQuery;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackDecisionAction;
import de.tum.cit.aet.hephaestus.mentor.feedback.delivery.PracticePageFeedbackRouter;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCheck;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCheckFacts;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCheckStage;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.reviews.model.ResultFacts;
import de.tum.cit.aet.hephaestus.reviews.result.ResultVisibilityPolicy;
import de.tum.cit.aet.hephaestus.reviews.spi.CurrentDeveloperLookup;
import de.tum.cit.aet.hephaestus.testconfig.SpiedClock;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.work.registry.RegisteredItemLabels;
import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/** Each reverse pair of the card's commands (CARD-COMMANDS § 4.3, § 12). */
class CardCommandReverseIntegrationTest extends AbstractCardCommandIntegrationTest {

    // The mocks of CardOfReplacedFeedbackIntegrationTest, so that both share one reviewed context.
    @MockitoBean
    CurrentDeveloperLookup currentDeveloper;

    @MockitoBean
    RegisteredItemLabels itemLabels;

    @MockitoBean
    ResultVisibilityPolicy resultVisibility;

    @MockitoBean
    PracticePageFeedbackRouter pageRouter;

    @TestBean(methodName = SpiedClock.SYSTEM_TIME)
    Clock clock;

    @MockitoSpyBean
    HistoryCustodyQuery historyCustody;

    /**
     * Evidence authorization has its own tests. The fixture's result has no capture custody, so the real policy admits
     * none of it: here the page shows the evidence of each card, which is then a full card. A card that shows only its
     * copy posts no missed words; {@code CardOfReplacedFeedbackIntegrationTest} proves it.
     */
    @BeforeEach
    void readAsThePerson() {
        when(currentDeveloper.currentDeveloperId()).thenReturn(Optional.of(developerId));
        when(currentDeveloper.currentDeveloperIdElseThrow()).thenReturn(developerId);
        when(resultVisibility.asOneRead(anyLong(), any()))
                .thenAnswer(call -> call.<Supplier<?>>getArgument(1).get());
        when(resultVisibility.permitsShown(anyLong(), anyCollection(), any(SourceUsePurpose.class)))
                .thenAnswer(call -> call.<Collection<ResultFacts>>getArgument(1).stream()
                        .map(ResultFacts::id)
                        .collect(Collectors.toSet()));
    }

    /** Each card of this class rests on the review's result, so the page shows its words. */
    @Override
    UUID page(UUID review) {
        UUID page = super.page(review);
        bind(feedback.findById(page).orElseThrow(), supportingResult);
        return page;
    }

    @Test
    void shouldRestoreAfterThePersonAsksAgainWhenDeliveryResumes() {
        var page = withdrawn();
        accepted(send(page, UUID.randomUUID(), card(page).path("revision").asString(), "POST_EXACT"));
        allowDelivery(false);
        run();
        assertThat(children()).allSatisfy(copy -> {
            assertThat(copy.getState()).isEqualTo(FeedbackCopyState.RETRACTED);
            assertThat(copy.getStopReason()).isEqualTo(FeedbackStopReason.INSTANCE_SILENCED);
        });

        allowDelivery(true);
        var retry = card(page);
        assertThat(retry.path("allowedCommands").get(0).asString()).isEqualTo("POST_EXACT");
        accepted(send(page, UUID.randomUUID(), retry.path("revision").asString(), "POST_EXACT"));
        run();
        assertThat(children()).allSatisfy(copy -> assertThat(copy.getState()).isEqualTo(FeedbackCopyState.POSTED));
    }

    @Test
    void shouldRestoreAfterThePersonAsksAgainWhenTheAccountThatWroteTheCopiesIsBack() {
        var page = withdrawn();
        provider.otherAccount = true;
        accepted(send(page, UUID.randomUUID(), card(page).path("revision").asString(), "POST_EXACT"));
        run();
        assertThat(children()).allSatisfy(copy -> {
            assertThat(copy.getState()).isEqualTo(FeedbackCopyState.RETRACTED);
            assertThat(copy.getStopReason()).isEqualTo(FeedbackStopReason.WRITTEN_BY_ANOTHER_ACCOUNT);
        });

        provider.otherAccount = false;
        var retry = card(page);
        assertThat(retry.path("allowedCommands").get(0).asString()).isEqualTo("POST_EXACT");
        accepted(send(page, UUID.randomUUID(), retry.path("revision").asString(), "POST_EXACT"));
        run();
        assertThat(children()).allSatisfy(copy -> {
            assertThat(copy.getState()).isEqualTo(FeedbackCopyState.POSTED);
            assertThat(copy.getStopReason()).isNull();
        });
    }

    /** The words that a restore without an answer put back stay on the work until the earlier account is back. */
    @Test
    void shouldWithdrawTheWordsOfALostRestoreOnceTheAccountThatWroteThemIsBack() {
        var page = withdrawn();
        var summary = children().getFirst().getId();
        accepted(send(page, UUID.randomUUID(), card(page).path("revision").asString(), "POST_EXACT"));
        provider.updateFailure = Failure.AFTER_CREATE;
        run();
        assertThat(provider.physical).containsEntry(summary, "Add a focused regression test.");
        provider.updateFailure = Failure.NONE;
        provider.otherAccount = true;
        withdraw();
        run();

        var onWork = card(page);
        assertThat(onWork.path("copyState").asString()).isEqualTo("POSTED");
        UUID refused = UUID.randomUUID();
        accepted(send(page, refused, onWork.path("revision").asString(), "WITHDRAW"));
        run();
        assertThat(command(page, refused).path("state").asString()).isEqualTo("REFUSED");
        assertThat(provider.physical).containsEntry(summary, "Add a focused regression test.");

        provider.otherAccount = false;
        UUID done = UUID.randomUUID();
        accepted(send(page, done, card(page).path("revision").asString(), "WITHDRAW"));
        run();
        assertThat(command(page, done).path("state").asString()).isEqualTo("DONE");
        assertThat(provider.physical).containsEntry(summary, "This feedback was withdrawn.");
        assertThat(card(page).path("copyState").asString()).isEqualTo("WITHDRAWN");
    }

    @Test
    void shouldKeepAnUnconfirmedRestoreWhenDeliveryPauses() {
        var page = withdrawn();
        accepted(send(page, UUID.randomUUID(), card(page).path("revision").asString(), "POST_EXACT"));
        jdbc.update(
                "UPDATE feedback_copy SET readback='TRANSIENT', last_error='No answer' "
                        + "WHERE workspace_id=? AND feedback_id=? AND state='RETRACTED'",
                workspace.getId(),
                feedbackId);
        allowDelivery(false);
        run();
        assertThat(children()).allSatisfy(copy -> {
            assertThat(copy.getStopReason()).isEqualTo(FeedbackStopReason.INSTANCE_SILENCED);
            assertThat(copy.getReadback()).isEqualTo(FeedbackCopyReadback.TRANSIENT);
            assertThat(copy.getLastError()).isEqualTo("No answer");
        });
    }

    private void allowDelivery(boolean allowed) {
        doReturn(new FeedbackCheck(
                        FeedbackCheckStage.EGRESS,
                        allowed,
                        allowed ? null : FeedbackStopReason.INSTANCE_SILENCED,
                        Instant.now(),
                        new FeedbackCheckFacts(0, 0, true, true, true, allowed, false, true, true, false)))
                .when(gate)
                .evaluate(any(), eq(FeedbackCheckStage.EGRESS));
    }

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
