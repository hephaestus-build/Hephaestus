package de.tum.cit.aet.hephaestus.mentor.feedback;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.mentor.feedback.response.FeedbackResponse;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackIds;
import de.tum.cit.aet.hephaestus.mentor.spi.ProblemAnswers;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.reviews.model.Problem;
import de.tum.cit.aet.hephaestus.reviews.spi.AnsweredProblems;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackResolution;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** The composition input reads matching private answers at the plan cutoff. */
@Tag("integration")
class AnsweredProblemsIntegrationTest extends AbstractFeedbackDeliveryIntegrationTest {
    @Autowired
    AnsweredProblems answers;

    @Autowired
    ProblemAnswers problemAnswers;

    private Problem problem;

    @BeforeEach
    void identifyTheProblem() {
        problem = problems.findByWorkspaceIdAndResultIdInOrderByResultIdAscPositionAsc(
                        workspace.getId(), List.of(supportingResult.getId()))
                .getFirst();
        jdbc.update("UPDATE problem SET identity='cover-failure' WHERE id=?", problem.getId());
    }

    @ParameterizedTest
    @CsvSource({
        "ON_WORK,DISAGREE",
        "ON_WORK,NOT_APPLICABLE",
        "PRACTICE_PAGE,DISAGREE",
        "PRACTICE_PAGE,NOT_APPLICABLE",
        "CONVERSATION,DISAGREE",
        "CONVERSATION,NOT_APPLICABLE"
    })
    void shouldFindAnswersFromAnyDestinationBeforeThePlanCutoff(
            FeedbackDestination destination, FeedbackResolution resolution) {
        var earlier = copyEarlier(jdbc, reviewId, supportingResult.getId(), problem.getId());
        answer(destination, resolution, earlier.review(), earlier.result(), earlier.problem());

        assertThat(answered(AT)).isEmpty();
        assertThat(answered(AT.plusSeconds(1))).containsExactly(problem.getId());
        assertThat(answers.answered(
                        workspace.getId(), developerId + 1, List.of(problem.getId()), AT.plusSeconds(1), reviewId))
                .isEmpty();
    }

    @Test
    void shouldFindAnAnsweredOccurrenceFromAnEarlierReview() {
        answer(
                FeedbackDestination.ON_WORK,
                FeedbackResolution.DISAGREE,
                reviewId,
                supportingResult.getId(),
                problem.getId());

        assertThat(answers.answered(
                        workspace.getId(), developerId, List.of(problem.getId()), AT.plusSeconds(1), UUID.randomUUID()))
                .containsExactly(problem.getId());
    }

    @Test
    void shouldIgnoreAnAnswerToThisReviewsOwnFeedback() {
        answer(
                FeedbackDestination.ON_WORK,
                FeedbackResolution.DISAGREE,
                reviewId,
                supportingResult.getId(),
                problem.getId());

        assertThat(answered(AT.plusSeconds(1))).isEmpty();
    }

    @Test
    void shouldGiveAConversationTheStandingAnswerToFeedbackOfAnyReview() {
        var earlier = copyEarlier(jdbc, reviewId, supportingResult.getId(), problem.getId());
        answer(
                FeedbackDestination.PRACTICE_PAGE,
                FeedbackResolution.NOT_APPLICABLE,
                earlier.review(),
                earlier.result(),
                earlier.problem());
        assertThat(answeredNow()).containsExactlyEntriesOf(Map.of(problem.getId(), FeedbackResolution.NOT_APPLICABLE));
        assertThat(problemAnswers.answeredNow(workspace.getId(), developerId + 1, List.of(problem.getId())))
                .isEmpty();

        // The feedback of this review counts too, and its later answer is the newest. Without an identity, only the
        // problem
        // itself matches.
        var own = answer(
                FeedbackDestination.PRACTICE_PAGE,
                FeedbackResolution.DISAGREE,
                reviewId,
                supportingResult.getId(),
                problem.getId(),
                AT.plusSeconds(1));
        assertThat(answeredNow()).containsExactlyEntriesOf(Map.of(problem.getId(), FeedbackResolution.DISAGREE));
        jdbc.update("UPDATE problem SET identity=NULL WHERE id=?", problem.getId());
        assertThat(answeredNow()).containsExactlyEntriesOf(Map.of(problem.getId(), FeedbackResolution.DISAGREE));

        responses.saveAndFlush(FeedbackResponse.builder()
                .id(UUID.randomUUID())
                .workspaceId(workspace.getId())
                .feedbackId(own)
                .createdAt(AT.plusSeconds(2))
                .build());
        assertThat(answeredNow()).as("the developer took the answer back").isEmpty();
    }

    /** The review would post the removed comment again. A conversation follows the answer that the developer took back. */
    @Test
    void shouldStillCountATakenBackDisagreementForAReviewWhenItRemovedTheComment() {
        UUID prior = answer(
                FeedbackDestination.ON_WORK,
                FeedbackResolution.DISAGREE,
                reviewId,
                supportingResult.getId(),
                problem.getId(),
                AT);
        responses.saveAndFlush(FeedbackResponse.builder()
                .id(UUID.randomUUID())
                .workspaceId(workspace.getId())
                .feedbackId(prior)
                .createdAt(AT.plusSeconds(1))
                .build());
        var copy = summary(feedback.findById(prior).orElseThrow(), FeedbackCopyState.RETRACTED);
        assertThat(answeredByAnotherReview()).isEmpty();

        jdbc.update("UPDATE feedback_copy SET removal_asked_at=? WHERE id=?", Timestamp.from(AT), copy.getId());

        assertThat(answeredByAnotherReview()).containsExactly(problem.getId());
        assertThat(answeredNow()).isEmpty();
    }

    /** The comment that went was about another problem of the same result, so nothing would post this one again. */
    @Test
    void shouldNotCountATakenBackDisagreementWhenAnotherProblemsCommentWasRemoved() {
        UUID other = Objects.requireNonNull(jdbc.queryForObject("""
                INSERT INTO problem SELECT (jsonb_populate_record(NULL::problem, to_jsonb(p)
                  || jsonb_build_object('id', gen_random_uuid()::text, 'position', 1, 'identity', NULL))).*
                FROM problem p WHERE p.id = ? RETURNING id
                """, UUID.class, problem.getId()));
        UUID prior = answer(
                FeedbackDestination.PRACTICE_PAGE,
                FeedbackResolution.DISAGREE,
                reviewId,
                supportingResult.getId(),
                problem.getId(),
                AT);
        responses.saveAndFlush(FeedbackResponse.builder()
                .id(UUID.randomUUID())
                .workspaceId(workspace.getId())
                .feedbackId(prior)
                .createdAt(AT.plusSeconds(1))
                .build());
        var comment = piece(FeedbackDestination.ON_WORK, FeedbackState.DELIVERED, AT);
        bind(comment, supportingResult);
        jdbc.update("UPDATE text_source SET problem_id=? WHERE feedback_id=?", other, comment.getId());
        var copy = summary(comment, FeedbackCopyState.RETRACTED);
        jdbc.update("UPDATE feedback_copy SET removal_asked_at=? WHERE id=?", Timestamp.from(AT), copy.getId());

        assertThat(answeredByAnotherReview()).isEmpty();

        jdbc.update("UPDATE text_source SET problem_id=? WHERE feedback_id=?", problem.getId(), comment.getId());
        assertThat(answeredByAnotherReview()).containsExactly(problem.getId());
    }

    private Set<UUID> answeredByAnotherReview() {
        return answers.answered(
                workspace.getId(), developerId, List.of(problem.getId()), AT.plusSeconds(5), UUID.randomUUID());
    }

    private Map<UUID, FeedbackResolution> answeredNow() {
        return problemAnswers.answeredNow(workspace.getId(), developerId, List.of(problem.getId()));
    }

    private Set<UUID> answered(Instant asOf) {
        return answers.answered(workspace.getId(), developerId, List.of(problem.getId()), asOf, reviewId);
    }

    record Earlier(UUID review, UUID result, UUID problem) {}

    /** An earlier review of the same practice on the same work, whose ended result found the same problem. */
    static Earlier copyEarlier(JdbcTemplate jdbc, UUID reviewId, UUID resultId, UUID problemId) {
        UUID review = UUID.randomUUID();
        UUID result = UUID.randomUUID();
        jdbc.update("""
            INSERT INTO review SELECT (jsonb_populate_record(NULL::review, to_jsonb(v)
              || jsonb_build_object('id', ?::text))).* FROM review v WHERE v.id = ?
            """, review.toString(), reviewId);
        jdbc.update("""
            INSERT INTO review_practice SELECT (jsonb_populate_record(NULL::review_practice, to_jsonb(p)
              || jsonb_build_object('review_id', ?::text))).* FROM review_practice p WHERE p.review_id = ?
            """, review.toString(), reviewId);
        jdbc.update("""
            INSERT INTO review_item (workspace_id, review_id, practice_id, item_id,item_kind,item_path, item_version)
            SELECT workspace_id, ?, practice_id, item_id,item_kind,item_path, item_version FROM review_item WHERE review_id = ?
            """, review, reviewId);
        // One statement: a NOT_MET result must hold its problem when the statement ends.
        UUID copiedProblem = Objects.requireNonNull(
                jdbc.queryForObject("""
                    WITH copied AS (
                      INSERT INTO result SELECT (jsonb_populate_record(NULL::result, to_jsonb(r)
                        || jsonb_build_object('id', ?::text, 'review_id', ?::text,
                          'ended_at', r.recorded_at, 'end_reason', 'REPLACED'))).*
                      FROM result r WHERE r.id = ? RETURNING id)
                    INSERT INTO problem SELECT (jsonb_populate_record(NULL::problem, to_jsonb(p)
                      || jsonb_build_object('id', gen_random_uuid()::text, 'result_id', (SELECT id FROM copied)::text))).*
                    FROM problem p WHERE p.id = ? RETURNING id
                    """, UUID.class, result.toString(), review.toString(), resultId, problemId));
        return new Earlier(review, result, copiedProblem);
    }

    /** Delivers a piece of {@code review} to {@code destination} about the problem, and records the developer's answer. */
    private void answer(
            FeedbackDestination destination,
            FeedbackResolution resolution,
            UUID review,
            UUID resultId,
            UUID problemId) {
        answer(destination, resolution, review, resultId, problemId, AT);
    }

    private UUID answer(
            FeedbackDestination destination,
            FeedbackResolution resolution,
            UUID review,
            UUID resultId,
            UUID problemId,
            Instant answeredAt) {
        var prior = feedback.saveAndFlush(Feedback.builder()
                .id(UUID.randomUUID())
                .workspaceId(workspace.getId())
                .reviewId(review)
                .itemKind(destination == FeedbackDestination.PRACTICE_PAGE ? null : "scm.pull_request")
                .itemId(destination == FeedbackDestination.PRACTICE_PAGE ? null : itemId)
                .developerId(developerId)
                .destination(destination)
                .state(FeedbackState.DELIVERED)
                .body("Add a focused regression test.")
                .createdAt(AT)
                .deliveredAt(AT)
                .build());
        basis.saveAndFlush(TextSource.builder()
                .id(FeedbackIds.basis(prior.getId(), resultId, problemId))
                .workspaceId(workspace.getId())
                .feedbackId(prior.getId())
                .resultId(resultId)
                .problemId(problemId)
                .developerId(developerId)
                .ordinal(0)
                .build());
        responses.saveAndFlush(FeedbackResponse.builder()
                .id(UUID.randomUUID())
                .workspaceId(workspace.getId())
                .feedbackId(prior.getId())
                .resolution(resolution)
                .comment(
                        resolution == FeedbackResolution.DISAGREE
                                ? "The failure case is covered by the contract test."
                                : null)
                .createdAt(answeredAt)
                .build());
        return prior.getId();
    }
}
