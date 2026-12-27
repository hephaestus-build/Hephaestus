package de.tum.cit.aet.hephaestus.mentor.feedback;

import static de.tum.cit.aet.hephaestus.reviews.result.ResultTestFixtures.resultBuilder;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.mentor.feedback.delivery.PracticePageSupportReader;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.review.FeedbackReviews;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.testconfig.ReviewHistoryStartRows;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;

class FeedbackBasisRepositoryIntegrationTest extends AbstractFeedbackIntegrationTest {
    @Autowired
    private FeedbackReviews reviews;

    @Autowired
    private PracticePageSupportReader support;

    @ParameterizedTest
    @CsvSource({"NO_AI, true, true", "CLOUD, false, false", ", true, false"})
    void shouldReadWhatTheDeveloperChoseForTheirFeedback(
            @Nullable String aiChoice, boolean deliveryEnabled, boolean refusesAi) {
        jdbc.update(
                "UPDATE account SET ai_choice = ?, ai_choice_at = CASE WHEN ? THEN now() END,"
                        + " feedback_delivery_enabled = ? WHERE id = ?",
                aiChoice,
                aiChoice != null,
                deliveryEnabled,
                developerId);

        assertThat(basis.policy(workspace.getId(), developerId)).hasValueSatisfying(policy -> {
            assertThat(policy.getRefusesAi()).isEqualTo(refusesAi);
            assertThat(policy.getDeliveryEnabled()).isEqualTo(deliveryEnabled);
        });
    }

    @Test
    void shouldReadOnlyThisWorkspacesBasisInItsStoredOrder() {
        var parent = piece(FeedbackDestination.PRACTICE_PAGE, FeedbackState.READY, null);
        var result = result();
        bind(parent, result);
        assertThat(basis.findByWorkspaceIdAndFeedbackIdOrderByOrdinalAscIdAsc(workspace.getId(), parent.getId()))
                .extracting(TextSource::getResultId)
                .containsExactly(result.getId());
        assertThat(basis.findByWorkspaceIdAndFeedbackIdOrderByOrdinalAscIdAsc(workspace.getId() + 1, parent.getId()))
                .isEmpty();
    }

    @Test
    void shouldKeepResultsAfterFeedbackIsDeleted() {
        var parent = piece(FeedbackDestination.PRACTICE_PAGE, FeedbackState.READY, null);
        var result = result();
        bind(parent, result);
        feedback.deleteById(parent.getId());
        feedback.flush();
        assertThat(basis.findByWorkspaceIdAndFeedbackIdOrderByOrdinalAscIdAsc(workspace.getId(), parent.getId()))
                .isEmpty();
        assertThat(results.findById(result.getId())).isPresent();
    }

    @Test
    void shouldReadPinnedOriginsInOneWorkspaceForTheSelectedReviews() {
        var backfill = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO"
                        + " review(id,workspace_id,item_id,item_kind,kind,item_version,origin,status,ordered_at,created_at,version_kind,audience)"
                        + " SELECT"
                        + " ?,workspace_id,item_id,item_kind,kind,item_version,'BACKFILL',status,ordered_at,created_at,version_kind,audience"
                        + " FROM review WHERE workspace_id=? AND id=?",
                backfill,
                workspace.getId(),
                reviewId);
        assertThat(reviews.sendFacts(workspace.getId(), List.of(reviewId, backfill)))
                .extracting(FeedbackReviews.SendFacts::origin)
                .containsExactlyInAnyOrder(ReviewOrigin.REQUEST, ReviewOrigin.BACKFILL);
        assertThat(reviews.sendFacts(workspace.getId() + 1, List.of(reviewId, backfill)))
                .isEmpty();
    }

    @Test
    void shouldSelectThePracticeSupportWhenMoreThanOneHundredOtherResultsAreNewer() {
        var expected = negativeResult();
        var otherPractice = result();
        for (int position = 1; position <= 100; position++) {
            currentResultOnNewWork(otherPractice, AT.plusSeconds(position), position);
        }
        var samePracticeMet = resultBuilder(otherPractice)
                .practiceId(expected.getPracticeId())
                .practiceVersionId(expected.getPracticeVersionId())
                .build();
        currentResultOnNewWork(samePracticeMet, AT.plusSeconds(101), 101);
        assertThat(support.select(
                                workspace.getId(),
                                developerId,
                                expected.getPracticeId(),
                                reviewId,
                                AT.plusSeconds(102),
                                null)
                        .evidence())
                .extracting(Result::getId)
                .containsExactly(expected.getId());
        assertThatThrownBy(() -> support.select(
                        workspace.getId() + 1,
                        developerId,
                        expected.getPracticeId(),
                        reviewId,
                        AT.plusSeconds(102),
                        null))
                .isInstanceOf(NoSuchElementException.class);
    }

    /** A card of a later review rests on no result from before the start; a review that crosses it keeps its own. */
    @Test
    void shouldSupportACardWithNoResultOfAnotherReviewFromBeforeTheHistoryStart() {
        var earlier = negativeResult();
        long practice = earlier.getPracticeId();
        var later = AT.plusSeconds(1);
        ReviewHistoryStartRows.set(jdbc, AT);
        assertThat(support.select(workspace.getId(), developerId, practice, UUID.randomUUID(), later, null)
                        .evidence())
                .as("a review created at the start")
                .extracting(Result::getId)
                .containsExactly(earlier.getId());

        ReviewHistoryStartRows.set(jdbc, later);

        assertThat(support.select(workspace.getId(), developerId, practice, UUID.randomUUID(), later, null)
                        .evidence())
                .as("for a later review")
                .isEmpty();
        assertThat(support.select(workspace.getId(), developerId, practice, reviewId, later, null)
                        .evidence())
                .as("for the review itself")
                .extracting(Result::getId)
                .containsExactly(earlier.getId());
    }

    @Test
    void shouldUseTheSuppliedTimeForThePracticeSupportLookback() {
        var expected = negativeResult();
        assertThat(support.select(
                                workspace.getId(),
                                developerId,
                                expected.getPracticeId(),
                                reviewId,
                                AT.plus(Duration.ofDays(90)),
                                null)
                        .evidence())
                .isEmpty();
        assertThat(support.select(
                                workspace.getId(),
                                developerId,
                                expected.getPracticeId(),
                                reviewId,
                                AT.plus(Duration.ofDays(1)),
                                null)
                        .evidence())
                .extracting(Result::getId)
                .containsExactly(expected.getId());
    }

    private void currentResultOnNewWork(Result template, Instant recordedAt, int sourceOffset) {
        long nextItem = Objects.requireNonNull(jdbc.queryForObject(
                "INSERT INTO item(workspace_id,kind,source_id,created_at) VALUES"
                        + " (?,'scm.pull_request',?,?) RETURNING id",
                Long.class,
                workspace.getId(),
                1000L + sourceOffset,
                Timestamp.from(AT)));
        var nextReview = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO"
                        + " review(id,workspace_id,item_id,item_kind,kind,item_version,origin,status,ordered_at,created_at,version_kind,audience)"
                        + " SELECT"
                        + " ?,workspace_id,?,(SELECT kind FROM item WHERE id=? AND workspace_id=?),'ITEM',item_version,origin,status,ordered_at,created_at,version_kind,audience"
                        + " FROM review WHERE workspace_id=? AND id=?",
                nextReview,
                nextItem,
                nextItem,
                workspace.getId(),
                workspace.getId(),
                template.getReviewId());
        jdbc.update(
                "INSERT INTO"
                        + " review_practice(review_id,practice_id,workspace_id,practice_version_id,status,method,level)"
                        + " SELECT ?,practice_id,workspace_id,practice_version_id,status,method,level FROM"
                        + " review_practice WHERE workspace_id=? AND review_id=? AND practice_id=?",
                nextReview,
                workspace.getId(),
                template.getReviewId(),
                template.getPracticeId());
        jdbc.update(
                "INSERT INTO"
                        + " review_item(review_id,practice_id,item_id,item_kind,item_path,workspace_id,item_version,state)"
                        + " VALUES (?,?,?,(SELECT kind FROM item WHERE id=? AND workspace_id=?),(SELECT path FROM item WHERE id=? AND workspace_id=?),?,'v1','LISTED')",
                nextReview,
                template.getPracticeId(),
                nextItem,
                nextItem,
                workspace.getId(),
                nextItem,
                workspace.getId(),
                workspace.getId());
        results.saveAndFlush(resultBuilder(template)
                .id(UUID.randomUUID())
                .itemId(nextItem)
                .reviewId(nextReview)
                .recordedAt(recordedAt)
                .build());
    }
}
