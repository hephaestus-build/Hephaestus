package de.tum.cit.aet.hephaestus.mentor.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.spi.HistoryCustodyQuery;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyInput;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurnRunRows;
import de.tum.cit.aet.hephaestus.mentor.feedback.delivery.PracticePageFeedbackRouter;
import de.tum.cit.aet.hephaestus.mentor.feedback.delivery.PracticePageSupportReader;
import de.tum.cit.aet.hephaestus.mentor.feedback.text.ComposedFeedback;
import de.tum.cit.aet.hephaestus.mentor.handler.FeedbackDraftBuilder;
import de.tum.cit.aet.hephaestus.mentor.handler.composition.FeedbackPackage;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackBasisInput;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCompositionTrace;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackDraft;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackIds;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobInput;
import de.tum.cit.aet.hephaestus.reviews.model.ResultFacts;
import de.tum.cit.aet.hephaestus.reviews.result.ResultVisibilityPolicy;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.TeamReviewRows;
import de.tum.cit.aet.hephaestus.reviews.spi.CurrentDeveloperLookup;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.testconfig.SpiedClock;
import de.tum.cit.aet.hephaestus.work.registry.RegisteredItemLabels;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionTemplate;

/** A review job or a conversation reads, replaces, claims or lists no team review's feedback (ADR 0167 decision 3). */
class TeamReviewJobPathsIntegrationTest extends AbstractFeedbackDeliveryIntegrationTest {

    @Autowired
    PracticePageSupportReader pageSupport;

    @Autowired
    JdbcClient client;

    @Autowired
    FeedbackSupersession supersession;

    @Autowired
    FeedbackReadService reads;

    // The mocks of FeedbackPreparationReceiptIntegrationTest, so that both share one reviewed context.
    @MockitoBean
    CurrentDeveloperLookup currentDeveloper;

    @MockitoBean
    RegisteredItemLabels itemLabels;

    @MockitoBean
    ResultVisibilityPolicy resultVisibility;

    @MockitoBean
    PracticePageFeedbackRouter pageRouter;

    @SuppressWarnings(
            "UnusedVariable") // Shares FeedbackPreparationReceiptIntegrationTest's context, which spies on the clock.
    @TestBean(methodName = SpiedClock.SYSTEM_TIME)
    Clock clock;

    @MockitoSpyBean
    HistoryCustodyQuery historyCustody;

    @BeforeEach
    void readAll() {
        when(resultVisibility.asOneRead(anyLong(), any()))
                .thenAnswer(i -> i.<Supplier<?>>getArgument(1).get());
        when(resultVisibility.permitsShown(anyLong(), anyList(), any())).thenAnswer(i -> {
            Collection<ResultFacts> facts = i.getArgument(1);
            return facts.stream().map(f -> f.id()).collect(Collectors.toSet());
        });
        when(pageRouter.supportsPattern(any(), anyList())).thenReturn(true);
    }

    @Test
    void shouldClaimNoConversationCopyOfATeamReview() {
        var proposal = conversation();
        store.prepareAll(workspace.getId(), reviewId, List.of(proposal));
        var rows = new TeamReviewRows(client);
        rows.readBy(reviewId, rows.team(workspace.getId(), developerId));
        assertThat(feedback.findShownIds(workspace.getId(), List.of(proposal.id())))
                .as("control: today's readers call this id unknown")
                .isEmpty();

        var claim = conversationClaims.claimConversationCopy(
                workspace.getId(), developerId, proposal.id(), runningTurn(), 1);

        var soft = new SoftAssertions();
        soft.assertThat(claim).as("claim of a team review's feedback").isEmpty();
        soft.assertThat(feedback.findById(proposal.id()).orElseThrow().getState())
                .as("state of the team row")
                .isEqualTo(FeedbackState.READY);
        soft.assertThat(copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(workspace.getId(), proposal.id()))
                .allSatisfy(copy -> assertThat(copy.getWriteStartedAt()).isNull());
        soft.assertAll();
    }

    @Test
    void shouldGiveAReviewJobNoPreviousPracticePageCardOfATeamReview() {
        UUID card = teamCard();

        var selection = pageSupport.select(
                workspace.getId(),
                developerId,
                supportingResult.getPracticeId(),
                supportingResult.getReviewId(),
                Instant.now(),
                null);

        assertThat(selection.previous())
                .as("previous card of a job, team card %s", card)
                .isEmpty();
    }

    @Test
    void shouldNotReplaceATeamCardWhenAReviewJobPreparesAPracticePageCard() {
        UUID card = teamCard();
        var job = new ReviewJob();
        job.setId(UUID.randomUUID());
        job.setWorkspaceId(workspace.getId());
        job.setReviewId(reviewId);
        job.setInput(new ReviewJobInput(itemId, List.of()));
        var composed = new ComposedFeedback(
                FeedbackDestination.PRACTICE_PAGE,
                List.of(supportingResult.getId()),
                null,
                List.of(),
                null,
                new FeedbackCompositionTrace(
                        List.of(new FeedbackCompositionTrace.CopySupport(
                                FeedbackCopyKind.SUMMARY,
                                0,
                                List.of(new FeedbackCompositionTrace.Support(supportingResult.getId(), null)))),
                        List.of(),
                        null,
                        null),
                new ComposedFeedback.Page("Cover the failure case", "No test.", "Add a test."));
        var draft = FeedbackDraftBuilder.build(
                        job,
                        new FeedbackPackage(
                                List.of(supportingResult.getId()), List.of(composed), false, null, null, null),
                        List.of(ReviewIntegrationData.admitted(supportingResult, developerId)),
                        Set.of(),
                        List.of(),
                        Map.of())
                .getFirst();

        store.prepareAll(workspace.getId(), reviewId, List.of(draft));

        var soft = new SoftAssertions();
        soft.assertThat(feedback.findById(card).orElseThrow().getState())
                .as("state of the team card")
                .isEqualTo(FeedbackState.READY);
        var next = feedback.findById(draft.id()).orElseThrow();
        soft.assertThat(next.getReplacesId()).as("replaces_id of the new card").isNull();
        soft.assertThat(next.getState()).as("state of the new card").isEqualTo(FeedbackState.READY);
        soft.assertAll();
    }

    @Test
    void shouldReplaceNoQueuedConversationFeedbackOfATeamReview() {
        var proposal = conversation();
        store.prepareAll(workspace.getId(), reviewId, List.of(proposal));
        var transaction = new TransactionTemplate(transactionManager);
        Supplier<Boolean> replaceable = () -> transaction.execute(status -> supersession.canReplaceConversation(
                workspace.getId(), proposal.id(), developerId, supportingResult.getPracticeId()));
        assertThat(replaceable.get())
                .as("before the review is a team's, as a control")
                .isTrue();

        var rows = new TeamReviewRows(client);
        rows.readBy(reviewId, rows.team(workspace.getId(), developerId));

        assertThat(replaceable.get()).isFalse();
    }

    @Test
    void shouldListNoCheckOfPrivateFeedbackOfAnOpenReview() {
        store.prepareAll(workspace.getId(), reviewId, List.of(draft(false)));
        UUID reader = copyOfReview();
        var rows = new TeamReviewRows(client);
        UUID resting = rows.feedback(reader, supportingResult, "PRACTICE_PAGE", "WITHHELD", "VOLUME_CAPPED", false);
        jdbc.update(
                "UPDATE feedback SET checks = (SELECT checks FROM feedback WHERE id = ?) WHERE id = ?",
                feedbackId,
                resting);
        assertThat(reads.reviewChecks(workspace.getId(), reader, developerId))
                .as("while the feedback is open, as a control")
                .isNotEmpty();

        // The upgrade made stored feedback private that belongs to an open review and rests on a team's result.
        jdbc.update("UPDATE feedback SET audience = 'PRIVATE' WHERE id = ?", resting);

        assertThat(reads.reviewChecks(workspace.getId(), reader, developerId)).isEmpty();
    }

    /**
     * A team review's unread practice-page card on the same practice, prepared before the supporting result. It rests on
     * the supporting result across the team boundary, which the basis trigger refuses: a team result of this practice
     * would need a second review run, and the job's readers hide the card for its review's audience alone.
     */
    private UUID teamCard() {
        UUID teamReview = copyOfReview();
        var rows = new TeamReviewRows(client);
        rows.readBy(teamReview, rows.team(workspace.getId(), developerId));
        UUID card = rows.feedbackAcrossTheBoundary(teamReview, supportingResult, "PRACTICE_PAGE", "READY", null, false);
        jdbc.update(
                "UPDATE feedback SET created_at = ? WHERE id = ?", Timestamp.from(AT.minus(1, ChronoUnit.HOURS)), card);
        assertThat(feedback.findShown(card, workspace.getId())).isEmpty();
        return card;
    }

    private UUID copyOfReview() {
        UUID copy = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO review SELECT (jsonb_populate_record(NULL::review, to_jsonb(v)
                  || jsonb_build_object('id', ?::text))).* FROM review v WHERE v.id = ?
                """, copy.toString(), reviewId);
        return copy;
    }

    private UUID runningTurn() {
        UUID conversationId = UUID.randomUUID(), turnId = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO conversation(id,workspace_id,account_id,created_at,last_activity_at)"
                        + " VALUES (?,?,?,now(),now())",
                conversationId,
                workspace.getId(),
                developerId);
        UUID run = UUID.randomUUID();
        jdbc.update(ConversationTurnRunRows.insert(run, workspace.getId(), conversationId, "RUNNING", 1));
        jdbc.update(
                "INSERT INTO conversation_turn(id,workspace_id,conversation_id,account_id,request_id,status,surface,"
                        + "attempt,run_id,started_at,created_at) VALUES (?,?,?,?,?,'RUNNING','APP',1,?,now(),now())",
                turnId,
                workspace.getId(),
                conversationId,
                developerId,
                turnId.toString(),
                run);
        return turnId;
    }

    private FeedbackDraft conversation() {
        UUID id = FeedbackIds.conversation(workspace.getId(), reviewId, developerId, List.of(supportingResult.getId()));
        UUID copyId = FeedbackIds.copy(id, FeedbackCopyKind.CHAT_TURN, 0);
        return new FeedbackDraft(
                id,
                workspace.getId(),
                reviewId,
                itemId,
                developerId,
                FeedbackDestination.CONVERSATION,
                FeedbackState.READY,
                null,
                "Discuss a focused regression test.",
                List.of(new FeedbackBasisInput(supportingResult.getId(), null, 0)),
                List.of(new FeedbackCopyInput(
                        copyId, FeedbackCopyKind.CHAT_TURN, 0, null, null, null, null, null, copyId.toString())),
                Map.of(),
                null,
                null);
    }
}
