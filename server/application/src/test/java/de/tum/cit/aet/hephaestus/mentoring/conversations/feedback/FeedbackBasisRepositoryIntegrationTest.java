package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.learning.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.runs.FeedbackReviews;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;

class FeedbackBasisRepositoryIntegrationTest extends AbstractFeedbackIntegrationTest {
    @Autowired
    private FeedbackReviews reviews;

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
        var result = check();
        bind(parent, result);
        assertThat(basis.findByWorkspaceIdAndFeedbackIdOrderByOrdinalAscIdAsc(workspace.getId(), parent.getId()))
                .extracting(TextSource::getCheckId)
                .containsExactly(result.getId());
        assertThat(basis.findByWorkspaceIdAndFeedbackIdOrderByOrdinalAscIdAsc(workspace.getId() + 1, parent.getId()))
                .isEmpty();
    }

    @Test
    void shouldKeepResultsAfterFeedbackIsDeleted() {
        var parent = piece(FeedbackDestination.PRACTICE_PAGE, FeedbackState.READY, null);
        var result = check();
        bind(parent, result);
        feedback.deleteById(parent.getId());
        feedback.flush();
        assertThat(basis.findByWorkspaceIdAndFeedbackIdOrderByOrdinalAscIdAsc(workspace.getId(), parent.getId()))
                .isEmpty();
        assertThat(checks.findById(result.getId())).isPresent();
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
}
