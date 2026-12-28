package de.tum.cit.aet.hephaestus.mentor.feedback;

import static de.tum.cit.aet.hephaestus.accounts.auth.oauth.VerifiedAccountClaimFixture.verifiedClaim;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.fail;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyInput;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.mentor.adapter.privacy.PracticesPersonDataCatalog;
import de.tum.cit.aet.hephaestus.mentor.feedback.metrics.FeedbackMetrics;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackBasisInput;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCheck;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCheckFacts;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackDraft;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackIds;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewSilences;
import de.tum.cit.aet.hephaestus.mentor.spi.SilenceReason;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.reviews.review.FeedbackOfResults;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewTermination;
import de.tum.cit.aet.hephaestus.reviews.review.TeamReviewRows;
import de.tum.cit.aet.hephaestus.reviews.review.dto.FeedbackAfterReviewDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.FeedbackAfterReviewDTO.Outcome;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackProducer;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewCompletion;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewEnded;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.MockSecurityContextUtils;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * What a review leaves behind about Hephaestus's feedback: one record for the work and one for each person, which says
 * that there is feedback, that it is still open, or why there is none.
 */
class ReviewFeedbackIntegrationTest extends AbstractFeedbackDeliveryIntegrationTest {
    @Autowired
    private FeedbackOfResults feedbackOfResults;

    @Autowired
    private JsonMapper json;

    @Test
    void shouldGiveTheSameAnswerWithNoRecordAsWithTheNeutralReason() {
        var before = SecurityContextHolder.getContext();
        try {
            SecurityContextHolder.setContext(MockSecurityContextUtils.createSecurityContext(
                    Long.toString(developerId), new String[0], "review-reader"));
            long ws = workspace.getId();
            var ids = List.of(reviewId);
            var missing = Objects.requireNonNull(
                    feedbackOfResults.afterReviews(ws, ids, true).get(reviewId));
            assertThat(missing).isEqualTo(new FeedbackAfterReviewDTO(Outcome.NO_FEEDBACK, Outcome.NO_FEEDBACK));
            record(reviewId, developerId, "SILENT", "NO_FEEDBACK");
            inTransaction(() -> silences.onWork(ws, reviewId, SilenceReason.NO_FEEDBACK));
            assertThat(json.writeValueAsString(Objects.requireNonNull(
                            feedbackOfResults.afterReviews(ws, ids, true).get(reviewId))))
                    .isEqualTo(json.writeValueAsString(missing));
        } finally {
            SecurityContextHolder.setContext(before);
        }
    }

    @Test
    void shouldShowOnlyTheReadersOwnDecisionOnThePracticePage() {
        var before = SecurityContextHolder.getContext();
        try {
            long ws = workspace.getId();
            var ids = List.of(reviewId);
            inTransaction(() -> silences.onWork(ws, reviewId, SilenceReason.NEWER_REVIEW));
            var staff = feedbackOfResults.afterReviews(ws, ids, false);
            record(reviewId, developerId, "SILENT", "NOT_WRITTEN");
            SecurityContextHolder.setContext(MockSecurityContextUtils.createSecurityContext(
                    Long.toString(developerId), new String[0], "review-reader"));
            assertThat(Objects.requireNonNull(
                            feedbackOfResults.afterReviews(ws, ids, true).get(reviewId)))
                    .isEqualTo(new FeedbackAfterReviewDTO(Outcome.NEWER_REVIEW, Outcome.NOT_WRITTEN));
            assertThat(feedbackOfResults.afterReviews(ws, ids, false)).isEqualTo(staff);
            assertThat(json.writeValueAsString(staff.get(reviewId))).doesNotContain("personal");
            assertThat(Objects.requireNonNull(staff.get(reviewId)).work()).isEqualTo(Outcome.NEWER_REVIEW);
            SecurityContextHolder.setContext(MockSecurityContextUtils.createSecurityContext(
                    Long.toString(developerId + 1), new String[0], "another-reader"));
            assertThat(Objects.requireNonNull(feedbackOfResults
                                    .afterReviews(ws, ids, true)
                                    .get(reviewId))
                            .personal())
                    .isEqualTo(Outcome.NO_FEEDBACK);
            assertThat(Objects.requireNonNull(feedbackOfResults
                                    .afterReviews(ws + 1, ids, false)
                                    .get(reviewId))
                            .work())
                    .isEqualTo(Outcome.NO_FEEDBACK);
        } finally {
            SecurityContextHolder.setContext(before);
        }
    }

    @Test
    void shouldDistinguishACommentThatMayHaveArrivedFromOneThatWaitsToBeSent() {
        long ws = workspace.getId();
        var ids = List.of(reviewId);
        prepare(false);
        var waiting = Objects.requireNonNull(
                feedbackOfResults.afterReviews(ws, ids, false).get(reviewId));
        assertThat(waiting.work()).isEqualTo(Outcome.NO_FEEDBACK);
        jdbc.update("UPDATE feedback SET state = 'UNCONFIRMED' WHERE workspace_id = ? AND id = ?", ws, feedbackId);
        assertThat(Objects.requireNonNull(
                                feedbackOfResults.afterReviews(ws, ids, false).get(reviewId))
                        .work())
                .isEqualTo(Outcome.PENDING);
        jdbc.update(
                "UPDATE feedback SET state = 'WITHHELD', stop_reason = 'WORK_COPY_OFF' WHERE workspace_id = ? AND id = ?",
                ws,
                feedbackId);
        assertThat(Objects.requireNonNull(
                        feedbackOfResults.afterReviews(ws, ids, false).get(reviewId)))
                .isEqualTo(waiting);
    }

    @ParameterizedTest
    @EnumSource(
            value = FeedbackState.class,
            names = {"READY", "REPLACED", "FAILED"})
    void shouldShowTheWritingFailureUntilThePersonalTextIsReady(FeedbackState state) {
        var before = SecurityContextHolder.getContext();
        try {
            SecurityContextHolder.setContext(MockSecurityContextUtils.createSecurityContext(
                    Long.toString(developerId), new String[0], "review-reader"));
            long ws = workspace.getId();
            var ids = List.of(reviewId);
            var first = negativeResult();
            store.prepareAll(ws, reviewId, List.of(withheld(first.getId(), FeedbackStopReason.COMPOSER_WITHHELD)));
            assertThat(Objects.requireNonNull(feedbackOfResults
                                    .afterReviews(ws, ids, true)
                                    .get(reviewId))
                            .personal())
                    .isEqualTo(Outcome.NO_FEEDBACK);
            store.prepareAll(
                    ws, reviewId, List.of(withheld(supportingResult.getId(), FeedbackStopReason.NOT_COMPOSED)));
            assertThat(Objects.requireNonNull(feedbackOfResults
                                    .afterReviews(ws, ids, true)
                                    .get(reviewId))
                            .personal())
                    .isEqualTo(Outcome.NOT_WRITTEN);
            preparations.prepareRepair(ws, reviewId, conversation(supportingResult.getId()));
            assertThat(jdbc.update("""
                    UPDATE feedback SET state = ? WHERE workspace_id = ? AND review_id = ?
                    AND state = 'READY' AND destination = 'CONVERSATION' AND delivered_at IS NULL
                    """, state.name(), ws, reviewId)).isOne();
            assertThat(Objects.requireNonNull(feedbackOfResults
                                    .afterReviews(ws, ids, true)
                                    .get(reviewId))
                            .personal())
                    .isEqualTo(Outcome.FEEDBACK);
        } finally {
            SecurityContextHolder.setContext(before);
        }
    }

    @ParameterizedTest
    @EnumSource(
            value = FeedbackStopReason.class,
            names = {"PERSON_SUPPRESSED", "FEEDBACK_OFF", "FEEDBACK_ON_REQUEST"})
    @NullSource
    void shouldGiveOneAnswerWhenThereIsNoPersonalFeedbackToShow(@Nullable FeedbackStopReason reason) {
        var before = SecurityContextHolder.getContext();
        try {
            SecurityContextHolder.setContext(MockSecurityContextUtils.createSecurityContext(
                    Long.toString(developerId), new String[0], "review-reader"));
            long ws = workspace.getId();
            var ids = List.of(reviewId);
            var missing = json.writeValueAsString(
                    feedbackOfResults.afterReviews(ws, ids, true).get(reviewId));
            if (reason == null) record(reviewId, developerId, "FEEDBACK", null);
            else store.prepareAll(ws, reviewId, List.of(withheld(supportingResult.getId(), reason)));
            var decision = Objects.requireNonNull(
                    feedbackOfResults.afterReviews(ws, ids, true).get(reviewId));
            assertThat(json.writeValueAsString(decision)).isEqualTo(missing);
        } finally {
            SecurityContextHolder.setContext(before);
        }
    }

    private static final String REFUSES = "ck_test_refuses_review_feedback";

    @Autowired
    private ItemIndexService itemLocks;

    @Autowired
    private ReviewEnded ended;

    @Autowired
    private ReviewSilences silences;

    @Autowired
    private ReviewTermination reviews;

    @Autowired
    private FeedbackPreparationStore preparations;

    @Autowired
    private FeedbackLineages lineages;

    @Autowired
    private PracticesPersonDataCatalog personData;

    @Autowired
    private MeterRegistry registry;

    @Autowired
    private OwnerScope owners;

    /** The records are workspace rows, which the application's role reads only for a bound workspace. */
    private final JdbcTemplate owner = PostgreSQLTestContainer.ownerJdbc();

    @ParameterizedTest
    @CsvSource({
        "true,  LEGACY,       COMPLETE,  ,                    SILENT:NOTHING_TO_SAY,      SILENT:NO_FEEDBACK",
        "true,  LEGACY,       PARTIAL,   EXECUTION_INCOMPLETE, SILENT:NO_FEEDBACK, SILENT:NO_FEEDBACK",
        "false, LEGACY,       PARTIAL,   EXECUTION_INCOMPLETE, SILENT:REVIEW_NOT_FINISHED, SILENT:REVIEW_NOT_FINISHED",
        "true,  LEGACY,       PARTIAL,   EVIDENCE_TOO_LARGE, SILENT:NO_FEEDBACK, SILENT:NO_FEEDBACK",
        "false, LEGACY,       PARTIAL,   EVIDENCE_TOO_LARGE, SILENT:REVIEW_NOT_FINISHED, SILENT:REVIEW_NOT_FINISHED",
        "true,  LEGACY,       PARTIAL,   REPLACED,             SILENT:NEWER_REVIEW, SILENT:NEWER_REVIEW",
        "true,  LEGACY,       PARTIAL,   SOURCES_MOVED,        SILENT:WORK_CHANGED, SILENT:WORK_CHANGED",
        "true,  OBSERVATIONS, COMPLETE,  ,                    SILENT:OBSERVATIONS_ONLY,   SILENT:OBSERVATIONS_ONLY",
        "false, LEGACY,       FAILED,    EXECUTION_FAILED,     SILENT:REVIEW_NOT_FINISHED, SILENT:REVIEW_NOT_FINISHED",
        "false, ,             CANCELLED, REPLACED,             SILENT:NEWER_REVIEW,        SILENT:NEWER_REVIEW",
        "false, ,             CANCELLED, SOURCES_MOVED,        SILENT:WORK_CHANGED,        SILENT:WORK_CHANGED",
        "false, ,             CANCELLED, CANCELLED,            SILENT:NO_FEEDBACK,         SILENT:NO_FEEDBACK",
        "false, ,             PARTIAL,   READINESS_REFUSED,    SILENT:NO_FEEDBACK,         SILENT:NO_FEEDBACK",
        "false, LEGACY,       PARTIAL,   COMPOSITION_UNCONFIRMED, SILENT:NO_FEEDBACK,     SILENT:NO_FEEDBACK",
        "false, ,             CANCELLED, TEAM_AI_NOT_PERMITTED, SILENT:NO_FEEDBACK,    SILENT:NO_FEEDBACK",
        "false, ,             CANCELLED, STALE_ROLLOUT_REVISION, SILENT:NO_FEEDBACK,   SILENT:NO_FEEDBACK",
        "false, ,             CANCELLED, PRACTICES_DISABLED,   SILENT:REVIEW_NOT_FINISHED, SILENT:REVIEW_NOT_FINISHED",
        "false, ,             CANCELLED, PERSON_DATA_ERASED,   SILENT:NO_FEEDBACK,     SILENT:NO_FEEDBACK"
    })
    void shouldRecordOnceHowAReviewWithoutFeedbackEnded(
            boolean completedAndSealed,
            @Nullable FeedbackProducer producer,
            ReviewStatus status,
            @Nullable ReviewStopReason reason,
            String person,
            String work) {
        tell(end(producer, status, reason, completedAndSealed, Set.of(), developerId));
        var first = changes();
        tell(end(producer, status, reason, completedAndSealed, Set.of(), developerId));

        assertThat(ofPerson(developerId)).containsExactly(person);
        assertThat(ofWork()).containsExactly(work);
        assertThat(changes()).as("the same end told again changes nothing").isEqualTo(first);
    }

    /** The writer that writes while the review runs is done when it ends. */
    @Test
    void shouldRecordTheFeedbackOnTheWorkAndNoneToThePerson() {
        aboutTheDeveloper(FeedbackProducer.LEGACY);
        prepare(false);
        assertThat(ofWork()).containsExactly("FEEDBACK");

        complete();

        assertThat(ofWork()).containsExactly("FEEDBACK");
        assertThat(ofPerson(developerId)).containsExactly("SILENT:NO_FEEDBACK");
    }

    @Test
    void shouldReplaceTheReasonWhenARepairWritesTheFeedbackAfterTheEnd() {
        aboutTheDeveloper(FeedbackProducer.LEGACY);
        complete();
        assertThat(ofWork()).containsExactly("SILENT:NO_FEEDBACK");
        assertThat(ofPerson(developerId)).containsExactly("SILENT:NO_FEEDBACK");

        preparations.prepareRepair(workspace.getId(), reviewId, conversation(supportingResult.getId()));

        assertThat(ofPerson(developerId)).containsExactly("FEEDBACK");
        assertThat(ofWork()).as("nothing was written on the work").containsExactly("SILENT:NO_FEEDBACK");
        // Neither the end told again nor a late reason takes the feedback back.
        tell(end(FeedbackProducer.LEGACY, ReviewStatus.COMPLETE, null, Set.of(developerId), developerId));
        inTransaction(
                () -> silences.toPerson(workspace.getId(), reviewId, developerId, SilenceReason.PERSON_NOT_ELIGIBLE));
        assertThat(ofPerson(developerId)).containsExactly("FEEDBACK");
    }

    /** Each result can have a card of its own, and the review also a comment. */
    @Test
    void shouldKeepOneRecordForSeveralCardsOfWhichSomeWereWithheld() {
        var other = negativeResult();
        var withheld = withheld(other.getId(), FeedbackStopReason.COMPOSER_WITHHELD);
        store.prepareAll(
                workspace.getId(), reviewId, List.of(conversation(supportingResult.getId()), withheld, draft(false)));

        assertThat(feedback.findById(withheld.id()).orElseThrow().getState()).isEqualTo(FeedbackState.WITHHELD);
        assertThat(ofPerson(developerId)).containsExactly("FEEDBACK");
        assertThat(ofWork()).containsExactly("FEEDBACK");
    }

    /** Whatever recorded the reason first knew more than the end of the review does. */
    @Test
    void shouldKeepAReasonThatCameBeforeTheEnd() {
        inTransaction(() -> {
            silences.toPerson(workspace.getId(), reviewId, developerId, SilenceReason.PERSON_NOT_ELIGIBLE);
            silences.onWork(workspace.getId(), reviewId, SilenceReason.NEWER_REVIEW);
        });

        tell(end(FeedbackProducer.LEGACY, ReviewStatus.COMPLETE, null, Set.of(), developerId));
        inTransaction(() -> silences.onWork(workspace.getId(), reviewId, SilenceReason.NOT_WRITTEN));

        assertThat(ofPerson(developerId)).containsExactly("SILENT:PERSON_NOT_ELIGIBLE");
        assertThat(ofWork()).containsExactly("SILENT:NEWER_REVIEW");
    }

    /** Each of the two ends for itself. */
    @Test
    void shouldEndTheRecordOfTheWorkAndOfThePersonApart() {
        record(reviewId, developerId, "OPEN", null);

        inTransaction(() -> silences.onWork(workspace.getId(), reviewId, SilenceReason.NOT_WRITTEN));

        assertThat(ofWork()).containsExactly("SILENT:NOT_WRITTEN");
        assertThat(ofPerson(developerId)).containsExactly("OPEN");
    }

    /** Nothing is written on an issue, so whoever reads it never learns that a private text failed. */
    @Test
    void shouldEndTheRecordOfAnIssueAtOnce() {
        pin(reviewId, FeedbackProducer.LEGACY);
        tell(new ReviewEnded.End(
                workspace.getId(),
                reviewId,
                false,
                new ItemKind("scm.issue"),
                ReviewStatus.PARTIAL,
                ReviewStopReason.COMPOSITION_UNCONFIRMED,
                false,
                new TreeSet<>(List.of(developerId)),
                Set.of(developerId)));

        assertThat(ofPerson(developerId)).containsExactly("SILENT:NOT_WRITTEN");
        assertThat(ofWork()).containsExactly("SILENT:NO_FEEDBACK");
    }

    @Test
    void shouldKeepInstanceSilencePrivateWhenASealedReviewHasMissingResults() {
        aboutTheDeveloper(FeedbackProducer.LEGACY);
        store.prepareAll(
                workspace.getId(),
                reviewId,
                List.of(withheld(
                        FeedbackDestination.ON_WORK, supportingResult.getId(), FeedbackStopReason.INSTANCE_SILENCED)));
        var now = Instant.now();
        inTransaction(() -> reviews.complete(
                workspace.getId(),
                reviewId,
                new ReviewCompletion(ReviewStatus.PARTIAL, ReviewStopReason.EXECUTION_INCOMPLETE, now, now, true)));

        assertThat(jdbc.queryForList(
                        "SELECT destination || ':' || state || ':' || stop_reason FROM feedback WHERE review_id = ?",
                        String.class,
                        reviewId))
                .containsExactly("ON_WORK:WITHHELD:INSTANCE_SILENCED");
        assertThat(ofPerson(developerId)).containsExactly("SILENT:NO_FEEDBACK");
        assertThat(ofWork()).containsExactly("SILENT:NO_FEEDBACK");
    }

    /** Whoever reads the work cannot tell a setting or a private cause from a review that had nothing to say. */
    @ParameterizedTest
    @EnumSource(
            value = SilenceReason.class,
            names = {"NOTHING_TO_SAY", "NOT_ENABLED", "NO_LINKED_AUTHOR", "PERSON_NOT_ELIGIBLE", "NO_FEEDBACK"})
    void shouldRecordOneReasonOnTheWorkForASettingAndAPrivateCause(SilenceReason reason) {
        double before = settled("on_work", "not_written");
        record(reviewId, developerId, "OPEN", null);

        inTransaction(() -> {
            silences.toPerson(workspace.getId(), reviewId, developerId, reason);
            silences.onWork(workspace.getId(), reviewId, reason);
        });

        assertThat(ofPerson(developerId)).containsExactly("SILENT:" + reason);
        assertThat(ofWork()).containsExactly("SILENT:NO_FEEDBACK");
        assertThat(settled("on_work", "not_written")).as("nothing failed").isEqualTo(before);
    }

    /** Feedback on the work that nobody gets would tell every reader of the work that a practice was not met. */
    @ParameterizedTest
    @ValueSource(strings = {"by the writer", "by a setting of the person"})
    void shouldLookTheSameToAReaderOfTheWorkWhenAResultIsKeptBackAsWhenEverythingWasMet(String keptBack) {
        aboutTheDeveloper(FeedbackProducer.LEGACY);
        if (keptBack.equals("by the writer")) {
            store.prepareAll(
                    workspace.getId(),
                    reviewId,
                    List.of(withheld(
                            FeedbackDestination.ON_WORK,
                            supportingResult.getId(),
                            FeedbackStopReason.COMPOSER_WITHHELD)));
        } else {
            // doAnswer, since when(…) would call the stub that it replaces.
            doAnswer(call -> new FeedbackCheck(
                            call.getArgument(1),
                            false,
                            FeedbackStopReason.DELIVERY_OFF,
                            Instant.now(),
                            new FeedbackCheckFacts(0, 0, true, true, true, false, false, true, true, false)))
                    .when(gate)
                    .evaluate(any(), any());
            prepare(false);
        }
        assertThat(jdbc.queryForList("SELECT state FROM feedback WHERE review_id = ?", String.class, reviewId))
                .containsExactly("WITHHELD");
        complete();
        UUID everythingMet = anotherReview();
        pin(everythingMet, FeedbackProducer.LEGACY);
        inTransaction(() -> ended.reviewEnded(new ReviewEnded.End(
                workspace.getId(),
                everythingMet,
                false,
                new ItemKind("scm.pull_request"),
                ReviewStatus.COMPLETE,
                null,
                true,
                new TreeSet<>(List.of(developerId)),
                Set.of())));

        assertThat(ofWork()).containsExactly("SILENT:NO_FEEDBACK").isEqualTo(ofWork(everythingMet));
    }

    @Test
    void shouldCountOnceFeedbackThatCouldNotBeWritten() {
        double work = settled("on_work", "not_written");
        double page = settled("practice_page", "not_written");
        record(reviewId, developerId, "OPEN", null);

        for (int time = 0; time < 2; time++) {
            inTransaction(() -> {
                silences.toPerson(workspace.getId(), reviewId, developerId, SilenceReason.NOT_WRITTEN);
                silences.onWork(workspace.getId(), reviewId, SilenceReason.NOT_WRITTEN);
            });
        }

        assertThat(settled("on_work", "not_written")).isEqualTo(work + 1);
        assertThat(settled("practice_page", "not_written")).isEqualTo(page + 1);
    }

    /**
     * A review whose writer lost its server ends with no text and no stored failure. The person had a practice that was
     * not met, so a text for them was due. Nobody knows whether one was due on the work.
     */
    @Test
    void shouldCountALostTextOnlyForThePersonForWhomOneWasDue() {
        long met = anotherMember("Second author");
        double work = settled("on_work", "not_written");
        double page = settled("practice_page", "not_written");
        tell(end(
                FeedbackProducer.LEGACY,
                ReviewStatus.PARTIAL,
                ReviewStopReason.COMPOSITION_UNCONFIRMED,
                Set.of(developerId),
                developerId,
                met));

        assertThat(ofPerson(developerId)).containsExactly("SILENT:NOT_WRITTEN");
        assertThat(ofPerson(met)).containsExactly("SILENT:NO_FEEDBACK");
        assertThat(ofWork()).containsExactly("SILENT:NO_FEEDBACK");
        assertThat(settled("practice_page", "not_written")).isEqualTo(page + 1);
        assertThat(settled("on_work", "not_written")).isEqualTo(work);
    }

    /** The writer that writes while the review runs stores the failed text, which is counted as withheld feedback. */
    @Test
    void shouldNotCountAgainATextThatIsStoredAsWithheld() {
        aboutTheDeveloper(FeedbackProducer.LEGACY);
        double withheld = settled("conversation", "not_composed");
        double notWritten = settled("practice_page", "not_written");
        store.prepareAll(
                workspace.getId(),
                reviewId,
                List.of(withheld(supportingResult.getId(), FeedbackStopReason.NOT_COMPOSED)));
        complete();

        inTransaction(() -> silences.toPerson(workspace.getId(), reviewId, developerId, SilenceReason.NOT_WRITTEN));

        assertThat(ofPerson(developerId)).containsExactly("FEEDBACK");
        assertThat(settled("conversation", "not_composed")).isEqualTo(withheld + 1);
        assertThat(settled("practice_page", "not_written")).isEqualTo(notWritten);
    }

    @Test
    void shouldNotCountAgainAFailedTextOnTheWorkWhenTheRestOfTheReviewIsLost() {
        double before = settled("on_work", "not_written");
        store.prepareAll(
                workspace.getId(),
                reviewId,
                List.of(withheld(
                        FeedbackDestination.ON_WORK, supportingResult.getId(), FeedbackStopReason.NOT_COMPOSED)));

        tell(end(
                FeedbackProducer.LEGACY,
                ReviewStatus.PARTIAL,
                ReviewStopReason.COMPOSITION_UNCONFIRMED,
                Set.of(developerId),
                developerId));

        assertThat(ofWork()).containsExactly("SILENT:NO_FEEDBACK");
        assertThat(settled("on_work", "not_written")).isEqualTo(before);
    }

    /** An account that is gone, or one that an erasure holds, must not stop the end of a review. */
    @Test
    void shouldEndWithoutARecordForAnAccountThatIsGoneOrBeingErased() {
        long gone = Long.MAX_VALUE;
        tell(end(FeedbackProducer.LEGACY, ReviewStatus.COMPLETE, null, Set.of(), gone));
        assertThat(ofPerson(gone)).isEmpty();
        assertThat(ofWork()).containsExactly("SILENT:NO_FEEDBACK");

        long erased = anotherMember("Leaving author");
        jdbc.update("UPDATE account SET status = 'DELETING' WHERE id = ?", erased);
        UUID second = anotherReview();
        pin(second, FeedbackProducer.OBSERVATIONS);
        inTransaction(() -> ended.reviewEnded(new ReviewEnded.End(
                workspace.getId(),
                second,
                false,
                new ItemKind("scm.pull_request"),
                ReviewStatus.COMPLETE,
                null,
                true,
                new TreeSet<>(List.of(developerId, erased)),
                Set.of())));
        assertThat(owner.queryForList(
                        "SELECT audience || coalesce(':' || account_id, '') FROM review_feedback WHERE review_id = ?",
                        String.class,
                        second))
                .containsExactlyInAnyOrder("WORK", "PERSON:" + developerId);
    }

    @Test
    void shouldEndAReviewThatNamesNobody() {
        aboutTheDeveloper(FeedbackProducer.LEGACY);
        jdbc.update("UPDATE review_item SET detail = '{\"developerId\":null}'::jsonb WHERE review_id = ?", reviewId);

        complete();

        assertThat(ofWork()).hasSize(1);
        assertThat(owner.queryForObject(
                        "SELECT count(*) FROM review_feedback WHERE review_id = ? AND audience <> 'WORK'",
                        Long.class,
                        reviewId))
                .isZero();
    }

    /**
     * The record is written in the transaction that ends the review: when it cannot be written, the review stays open
     * and the next try ends it.
     */
    @Test
    void shouldRollTheEndBackWhenTheRecordCannotBeWrittenAndEndItOnTheNextTry() {
        aboutTheDeveloper(FeedbackProducer.LEGACY);
        owner.execute("ALTER TABLE review_feedback ADD CONSTRAINT " + REFUSES + " CHECK (review_id <> '" + reviewId
                + "' OR audience <> 'WORK')");
        try {
            assertThatThrownBy(this::complete).isInstanceOf(DataIntegrityViolationException.class);
            assertThat(status(reviewId)).isEqualTo("RUNNING");
            assertThat(ofPerson(developerId)).isEmpty();
        } finally {
            owner.execute("ALTER TABLE review_feedback DROP CONSTRAINT IF EXISTS " + REFUSES);
        }

        complete();

        assertThat(status(reviewId)).isEqualTo("COMPLETE");
        assertThat(ofPerson(developerId)).containsExactly("SILENT:NO_FEEDBACK");
        assertThat(ofWork()).containsExactly("SILENT:NO_FEEDBACK");
    }

    @Test
    void shouldEndAReviewWithoutAnItemVersion() {
        aboutTheDeveloper(FeedbackProducer.LEGACY);
        jdbc.update("UPDATE review SET item_version = NULL WHERE id = ?", reviewId);

        complete();

        assertThat(ofPerson(developerId)).containsExactly("SILENT:NO_FEEDBACK");
        assertThat(ofWork()).containsExactly("SILENT:NO_FEEDBACK");
    }

    /**
     * A send locks the item, then the person, then the feedback. The end of a review of the same work takes the item and
     * then the person too, so whichever comes second waits once, and neither fails.
     */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldLetASendAndTheEndOfAReviewOfTheSameWorkFollowEachOther(boolean sendFirst) throws Exception {
        aboutTheDeveloper(FeedbackProducer.LEGACY);
        prepare(false);
        var attempt = claimSend(feedbackId);
        var copy = children().getFirst().getId();
        Runnable send =
                () -> assertThat(transactions.fence(workspace.getId(), feedbackId, attempt, List.of(copy), List.of()))
                        .isTrue();
        Runnable end = () -> reviews.complete(workspace.getId(), reviewId, completion());

        if (sendFirst) inOrder(send, end);
        else inOrder(end, send);

        assertThat(status(reviewId)).isEqualTo("COMPLETE");
        assertThat(ofWork()).containsExactly("FEEDBACK");
        assertThat(ofPerson(developerId)).containsExactly("SILENT:NO_FEEDBACK");
    }

    /** Holding just the item distinguishes a wait for it from a wait for the same person's write fence. */
    @Test
    void shouldWaitForTheItemBeforeRecordingTheEndOfAReview() throws Exception {
        aboutTheDeveloper(FeedbackProducer.LEGACY);

        inOrder(
                () -> itemLocks.lock(workspace.getId(), itemId),
                () -> reviews.complete(workspace.getId(), reviewId, completion()));

        assertThat(status(reviewId)).isEqualTo("COMPLETE");
        assertThat(ofWork()).containsExactly("SILENT:NO_FEEDBACK");
    }

    @Test
    void shouldEndTwoReviewsOfTheSameWorkAtOnce() throws Exception {
        aboutTheDeveloper(FeedbackProducer.LEGACY);
        UUID second = anotherReview();

        inOrder(
                () -> reviews.complete(workspace.getId(), reviewId, completion()),
                () -> reviews.complete(workspace.getId(), second, completion()));

        assertThat(ofWork()).containsExactly("SILENT:NO_FEEDBACK");
        assertThat(owner.queryForList(
                        "SELECT state FROM review_feedback WHERE review_id = ? AND audience = 'WORK'",
                        String.class,
                        second))
                .containsExactly("SILENT");
    }

    @ParameterizedTest
    @CsvSource({"MENTOR, false", "MENTOR, true", "WORK_PLACE, false", "WORK_PLACE, true"})
    void shouldFinishAnEarlierCommentOnce(FeedbackProducer producer, boolean started) {
        long ws = workspace.getId();
        prepare(false);
        pin(reviewId, producer);
        complete();
        if (started) {
            provider.summaryFailure = Failure.AFTER_CREATE;
            sender.send(ws, feedbackId);
            assertThat(current().getState()).isEqualTo(FeedbackState.UNCONFIRMED);
            settledWrites();
            due();
        }

        newSender().send(ws, feedbackId);
        newSender().send(ws, feedbackId);

        assertThat(current().getState()).isEqualTo(FeedbackState.DELIVERED);
        assertThat(provider.summaryCreates).isOne();
        assertThat(ofWork()).containsExactly("FEEDBACK");
    }

    @Test
    void shouldCountOnlyThePersonsRecordsOnEachErasure() {
        var scope = new PersonScope(developerId, List.of(), List.of());
        var contributor = personData.contributors().stream()
                .filter(store -> store.store().equals("review_feedback"))
                .findFirst()
                .orElseThrow();
        long other = anotherMember("Another author");
        record(reviewId, developerId, "FEEDBACK", null);
        record(reviewId, other, "SILENT", "NO_FEEDBACK");
        UUID teamReview = anotherReview();
        var rows = new TeamReviewRows(JdbcClient.create(jdbc));
        rows.readBy(teamReview, rows.team(workspace.getId(), other));
        pin(teamReview, FeedbackProducer.TEAM);
        owner.update("""
                INSERT INTO review_feedback(id, workspace_id, review_id, audience, state)
                VALUES (gen_random_uuid(), ?, ?, 'WORK', 'FEEDBACK'), (gen_random_uuid(), ?, ?, 'TEAM', 'OPEN')
                """, workspace.getId(), reviewId, workspace.getId(), teamReview);
        var before = owner.queryForList("""
                SELECT id, state, changed_at FROM review_feedback WHERE workspace_id = ? AND account_id IS NULL ORDER BY id
                """, workspace.getId());
        assertThat(before).hasSize(2);

        inTransaction(() -> {
            owners.ofJob(developerId);
            var selection = contributor.select(scope);
            assertThat(contributor.erase(selection, scope)).isOne();
            assertThat(contributor.erase(selection, scope)).isZero();
        });

        assertThat(ofPerson(developerId)).isEmpty();
        assertThat(ofPerson(other)).containsExactly("SILENT:NO_FEEDBACK");
        assertThat(owner.queryForList("""
                SELECT id, state, changed_at FROM review_feedback WHERE workspace_id = ? AND account_id IS NULL ORDER BY id
                """, workspace.getId())).isEqualTo(before);
    }

    @Test
    void shouldJoinTheRecordsOfTwoAccountsAndKeepTheStrongerOfTheTwo() {
        var identity = new PersonIdentity(
                Objects.requireNonNull(ensureGitLabProvider().getId()),
                UUID.randomUUID().toString(),
                null);
        long unclaimed = people.ensureHuman(identity, "Unclaimed author").requireAccountId();
        long claimed = developerId;
        UUID onlyUnclaimed = anotherReview();
        UUID openAndClosed = anotherReview();
        record(reviewId, claimed, "FEEDBACK", null);
        record(reviewId, unclaimed, "SILENT", "NOT_WRITTEN");
        record(onlyUnclaimed, unclaimed, "OPEN", null);
        record(openAndClosed, claimed, "OPEN", null);
        record(openAndClosed, unclaimed, "SILENT", "NEWER_REVIEW");

        people.absorbUnclaimed(verifiedClaim(claimed, unclaimed, identity));

        assertThat(ofPerson(reviewId, claimed)).containsExactly("FEEDBACK");
        assertThat(ofPerson(onlyUnclaimed, claimed)).containsExactly("OPEN");
        assertThat(ofPerson(openAndClosed, claimed)).containsExactly("SILENT:NEWER_REVIEW");
        assertThat(owner.queryForObject(
                        "SELECT count(*) FROM review_feedback WHERE account_id = ?", Long.class, unclaimed))
                .isZero();
    }

    /** A person's record lives as long as feedback does, and never shorter than the feedback that it tells of. */
    @Test
    void shouldDeleteThePersonsExpiredRecordOnlyOnceItsFeedbackIsGone() {
        store.prepareAll(workspace.getId(), reviewId, List.of(conversation(supportingResult.getId())));
        UUID silent = anotherReview();
        record(silent, developerId, "SILENT", "NOTHING_TO_SAY");
        inTransaction(() -> silences.onWork(workspace.getId(), silent, SilenceReason.NOTHING_TO_SAY));
        owner.update(
                "UPDATE review_feedback SET changed_at = now() - interval '400 days' WHERE workspace_id = ?",
                workspace.getId());
        var cutoff = Instant.now().minusSeconds(365L * 86_400);

        assertThat(lineages.workspacesWithExpired(cutoff)).contains(workspace.getId());
        lineages.deleteExpired(workspace.getId(), cutoff);

        assertThat(ofPerson(silent, developerId)).isEmpty();
        assertThat(ofPerson(developerId)).as("its feedback is newer").containsExactly("FEEDBACK");
        assertThat(owner.queryForList("SELECT audience FROM review_feedback WHERE review_id = ?", String.class, silent))
                .containsExactly("WORK");
    }

    @Test
    void shouldRefuseARecordOfAnotherWorkspacesReview() {
        long elsewhere = Objects.requireNonNull(createWorkspace(
                        "feedback-elsewhere",
                        "Elsewhere",
                        "elsewhere-org",
                        AccountType.ORG,
                        persistUser("elsewhere-owner"))
                .getId());

        assertThatThrownBy(
                        () -> inTransaction(() -> silences.onWork(elsewhere, reviewId, SilenceReason.NOTHING_TO_SAY)))
                .isInstanceOf(DataIntegrityViolationException.class);

        assertThat(ofWork()).isEmpty();
    }

    /** A person's request writes that person's record and the record of the work, and no other. */
    @Test
    void shouldRefuseTheRecordOfAnotherPersonWhileAnAccountIsBound() {
        long other = anotherMember("Another author");

        assertThatThrownBy(() -> inTransaction(() -> {
                    owners.ofJob(developerId);
                    silences.toPerson(workspace.getId(), reviewId, other, SilenceReason.NOTHING_TO_SAY);
                }))
                .hasStackTraceContaining("record_review_feedback: another account is bound");
        assertThat(ofPerson(other)).isEmpty();

        inTransaction(() -> {
            owners.ofJob(developerId);
            silences.toPerson(workspace.getId(), reviewId, developerId, SilenceReason.NOTHING_TO_SAY);
            silences.onWork(workspace.getId(), reviewId, SilenceReason.NOTHING_TO_SAY);
        });
        assertThat(ofPerson(developerId)).containsExactly("SILENT:NOTHING_TO_SAY");
        assertThat(ofWork()).containsExactly("SILENT:NO_FEEDBACK");
    }

    /** The review's one practice is reused and names the developer, so the review can end complete. */
    private void aboutTheDeveloper(FeedbackProducer producer) {
        jdbc.update(
                "UPDATE review_item SET state = 'REUSED', result_id = ?,"
                        + " detail = jsonb_build_object('developerId', CAST(? AS bigint)) WHERE review_id = ?",
                supportingResult.getId(),
                developerId,
                reviewId);
        pin(reviewId, producer);
    }

    private void pin(UUID review, @Nullable FeedbackProducer producer) {
        jdbc.update(
                "UPDATE review SET feedback_producer = ? WHERE id = ?",
                producer == null ? null : producer.name(),
                review);
    }

    private void complete() {
        inTransaction(() -> reviews.complete(workspace.getId(), reviewId, completion()));
    }

    private static ReviewCompletion completion() {
        var now = Instant.now();
        return new ReviewCompletion(ReviewStatus.COMPLETE, null, now, now);
    }

    /** Another running review of the same work, with no practice. */
    private UUID anotherReview() {
        UUID review = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO review(id, workspace_id, item_id,item_kind, kind, item_version, origin, status, ordered_at,"
                        + " version_kind, audience)"
                        + " VALUES (?, ?, ?,(SELECT kind FROM item WHERE id=? AND workspace_id=?), 'ITEM', 'v2', 'REQUEST', 'RUNNING', now(), 'ITEM_REVISION', 'PERSONAL')",
                review,
                workspace.getId(),
                itemId,
                itemId,
                workspace.getId());
        return review;
    }

    private ReviewEnded.End end(
            @Nullable FeedbackProducer producer,
            ReviewStatus status,
            @Nullable ReviewStopReason reason,
            Set<Long> notMet,
            Long... people) {
        return end(producer, status, reason, status == ReviewStatus.COMPLETE, notMet, people);
    }

    private ReviewEnded.End end(
            @Nullable FeedbackProducer producer,
            ReviewStatus status,
            @Nullable ReviewStopReason reason,
            boolean completedAndSealed,
            Set<Long> notMet,
            Long... people) {
        pin(reviewId, producer);
        return new ReviewEnded.End(
                workspace.getId(),
                reviewId,
                false,
                new ItemKind("scm.pull_request"),
                status,
                reason,
                completedAndSealed,
                new TreeSet<>(List.of(people)),
                notMet);
    }

    private void tell(ReviewEnded.End end) {
        inTransaction(() -> ended.reviewEnded(end));
    }

    private FeedbackDraft conversation(UUID result) {
        UUID id = FeedbackIds.conversation(workspace.getId(), reviewId, developerId, List.of(result));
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
                List.of(new FeedbackBasisInput(result, null, 0)),
                List.of(turn(id)),
                Map.of(),
                null,
                null);
    }

    /** Private feedback always plans its one turn, also when it is withheld. */
    private static FeedbackCopyInput turn(UUID feedback) {
        UUID copy = FeedbackIds.copy(feedback, FeedbackCopyKind.CHAT_TURN, 0);
        return new FeedbackCopyInput(
                copy, FeedbackCopyKind.CHAT_TURN, 0, null, null, null, null, null, copy.toString());
    }

    private FeedbackDraft withheld(UUID result, FeedbackStopReason reason) {
        return withheld(FeedbackDestination.CONVERSATION, result, reason);
    }

    private FeedbackDraft withheld(FeedbackDestination destination, UUID result, FeedbackStopReason reason) {
        UUID id = FeedbackIds.withheld(workspace.getId(), reviewId, developerId, destination, result);
        return new FeedbackDraft(
                id,
                workspace.getId(),
                reviewId,
                itemId,
                developerId,
                destination,
                FeedbackState.WITHHELD,
                reason,
                null,
                List.of(new FeedbackBasisInput(result, null, 0)),
                destination == FeedbackDestination.CONVERSATION ? List.of(turn(id)) : List.of(),
                Map.of(),
                null,
                null);
    }

    private double settled(String destination, String reason) {
        return registry.get(FeedbackMetrics.FEEDBACK_SETTLED)
                .tags("destination", destination, "state", "withheld", "reason", reason)
                .counter()
                .count();
    }

    private void record(UUID review, long account, String state, @Nullable String reason) {
        owner.update(
                "INSERT INTO review_feedback(id, workspace_id, review_id, audience, account_id, state, reason)"
                        + " VALUES (gen_random_uuid(), ?, ?, 'PERSON', ?, ?, ?)",
                workspace.getId(),
                review,
                account,
                state,
                reason);
    }

    private List<@Nullable String> ofWork() {
        return ofWork(reviewId);
    }

    private List<@Nullable String> ofWork(UUID review) {
        return owner.queryForList(
                "SELECT concat_ws(':', state, reason) FROM review_feedback WHERE review_id = ? AND audience = 'WORK'",
                String.class,
                review);
    }

    private List<@Nullable String> ofPerson(long account) {
        return ofPerson(reviewId, account);
    }

    private List<@Nullable String> ofPerson(UUID review, long account) {
        return owner.queryForList(
                "SELECT concat_ws(':', state, reason) FROM review_feedback WHERE review_id = ? AND account_id = ?",
                String.class,
                review,
                account);
    }

    private List<Map<String, @Nullable Object>> changes() {
        return owner.queryForList(
                "SELECT id, changed_at FROM review_feedback WHERE review_id = ? ORDER BY id", reviewId);
    }

    private @Nullable String status(UUID review) {
        return jdbc.queryForObject("SELECT status FROM review WHERE id = ?", String.class, review);
    }

    private void inTransaction(Runnable work) {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> work.run());
    }

    /** Runs {@code second} while the open transaction of {@code first} holds its locks, then commits both. */
    private void inOrder(Runnable first, Runnable second) throws Exception {
        var holder = HeldTransaction.holdIn(new TransactionTemplate(transactionManager), jdbc, first);
        var backend = new AtomicInteger();
        var waiting = CompletableFuture.runAsync(
                () -> inTransaction(() -> {
                    backend.set(Objects.requireNonNull(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class)));
                    second.run();
                }),
                Thread::startVirtualThread);
        // Another session can wait for the first transaction too, so only the second one's own backend counts.
        holder.commitAfter(
                waiting,
                () -> await().atMost(Duration.ofSeconds(15)).until(() -> {
                    if (waiting.isDone()) {
                        waiting.get();
                        fail("The second transaction did not wait for the first.");
                    }
                    return backend.get() != 0 && holder.blocks(backend.get());
                }));
        waiting.get(30, TimeUnit.SECONDS);
    }
}
