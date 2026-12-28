package de.tum.cit.aet.hephaestus.reviews.trace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.reviews.result.ResultSourceAuthorization;
import de.tum.cit.aet.hephaestus.reviews.result.dto.ResultListDTO;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewContentStates;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewSummaryQueryService;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewContentState;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewLiveDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewLivePracticeDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewPracticeStage;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewRefDTO;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepKind;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepQuery;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepView;
import de.tum.cit.aet.hephaestus.reviews.trace.dto.FollowedItemTraceDTO;
import de.tum.cit.aet.hephaestus.reviews.trace.dto.ReviewStepsDTO;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.api.ItemRefDTO;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ReviewStepsServiceTest extends BaseUnitTest {
    /** The time of the answer and a read that fails would also say that there are steps. */
    @Test
    void shouldNotReadTheStepsOfAPersonalReview() {
        var id = UUID.randomUUID();
        var review = mock(Review.class);
        when(review.getAudience()).thenReturn(ReviewAudience.PERSONAL);
        var reviews = mock(ReviewSummaryQueryService.class);
        when(reviews.requireForTrialReader(1L, id, 2L)).thenReturn(review);
        var steps = mock(ReviewStepQuery.class);
        var service = new ReviewStepsService(
                reviews,
                mock(ReviewContentStates.class),
                steps,
                mock(ResultSourceAuthorization.class),
                mock(OwnItemTraceQueryService.class));

        assertThat(service.ofReview(1L, id, 2L))
                .isEqualTo(new ReviewStepsDTO(id, ReviewContentState.HIDDEN, List.of()));
        assertThatThrownBy(() -> service.one(1L, id, UUID.randomUUID(), 2L))
                .isInstanceOf(EntityNotFoundException.class);
        verifyNoInteractions(steps);
    }

    @Test
    void shouldLeaveOutThePracticesWhoseResultThePersonDoesNotSee() {
        var steps = mock(ReviewStepQuery.class);
        var own = mock(OwnItemTraceQueryService.class);
        var id = UUID.randomUUID();
        when(steps.ofPractices(eq(1L), eq(id), any())).thenReturn(List.of(step()));
        var page = page(
                ReviewStatus.PARTIAL,
                List.of("shown"),
                Map.of(
                        "shown", ReviewPracticeStage.DONE,
                        "result-not-shown", ReviewPracticeStage.DONE,
                        "withheld", ReviewPracticeStage.WITHHELD,
                        "failed", ReviewPracticeStage.FAILED));
        when(own.followed(1L, 3L, id)).thenReturn(page);

        assertThat(own(steps, own).ofOwnReview(1L, 3L, id).steps()).hasSize(1);
        verify(steps).ofPractices(1L, id, Set.of("shown", "failed"));
    }

    @Test
    void shouldKeepTheStepsOfAPracticeThatIsDoneWhileTheReviewRuns() {
        var steps = mock(ReviewStepQuery.class);
        var own = mock(OwnItemTraceQueryService.class);
        var id = UUID.randomUUID();
        when(steps.ofPractices(eq(1L), eq(id), any())).thenReturn(List.of(step()));
        var page = page(ReviewStatus.RUNNING, List.of(), Map.of("done", ReviewPracticeStage.DONE));
        when(own.followed(1L, 3L, id)).thenReturn(page);

        assertThat(own(steps, own).ofOwnReview(1L, 3L, id).steps()).hasSize(1);
        verify(steps).ofPractices(1L, id, Set.of("done"));
    }

    @Test
    void shouldShowNoStepOnceAPracticeWasWithheldDuringTheRead() {
        var steps = mock(ReviewStepQuery.class);
        var own = mock(OwnItemTraceQueryService.class);
        var id = UUID.randomUUID();
        when(steps.ofPractices(eq(1L), eq(id), any())).thenReturn(List.of(step()));
        var before = page(ReviewStatus.RUNNING, List.of(), Map.of("one", ReviewPracticeStage.RUNNING));
        var after = page(ReviewStatus.RUNNING, List.of(), Map.of("one", ReviewPracticeStage.WITHHELD));
        when(own.followed(1L, 3L, id)).thenReturn(before, after);

        assertThat(own(steps, own).ofOwnReview(1L, 3L, id).steps()).isEmpty();
    }

    private static ReviewStepView step() {
        return new ReviewStepView(
                UUID.randomUUID(),
                UUID.randomUUID(),
                "read",
                null,
                "read",
                null,
                ReviewStepKind.READ,
                null,
                0,
                UUID.randomUUID(),
                "a",
                ReviewStepView.State.RUNNING,
                null,
                Instant.now(),
                null,
                ReviewStepView.Content.NONE,
                null,
                null,
                null);
    }

    private static ReviewStepsService own(ReviewStepQuery steps, OwnItemTraceQueryService own) {
        return new ReviewStepsService(
                mock(ReviewSummaryQueryService.class),
                mock(ReviewContentStates.class),
                steps,
                mock(ResultSourceAuthorization.class),
                own);
    }

    private static FollowedItemTraceDTO page(
            ReviewStatus status, List<String> answered, Map<String, ReviewPracticeStage> practices) {
        var results = answered.stream()
                .map(slug -> {
                    var result = mock(ResultListDTO.class);
                    when(result.practiceSlug()).thenReturn(slug);
                    return result;
                })
                .toList();
        var rows = practices.entrySet().stream()
                .map(row -> new ReviewLivePracticeDTO(row.getKey(), row.getKey(), row.getValue(), null, null, null))
                .toList();
        return new FollowedItemTraceDTO(
                mock(ItemRefDTO.class),
                mock(ReviewRefDTO.class),
                List.of(),
                results,
                new ReviewLiveDTO(status, false, null, rows));
    }
}
