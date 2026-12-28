package de.tum.cit.aet.hephaestus.reviews.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewFeedbackRepairs;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewFreshness;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStart.SourceWait;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceQueries;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.Mock;
import tools.jackson.databind.node.JsonNodeFactory;

class ReviewStartServiceTest extends BaseUnitTest {
    private static final long WORKSPACE = 17;
    private static final UUID REVIEW = UUID.fromString("b43146d6-0e12-4775-8a2d-4459b4a279a1");
    private static final Instant NOW = Instant.parse("2026-10-31T19:00:00Z");

    @Mock
    private ReviewRepository reviews;

    @Mock
    private ProductItemQuery items;

    @Test
    void shouldStartAQueuedReviewAndKeepItsExistingChecks() {
        var checks = JsonNodeFactory.instance.objectNode().put("selectionComplete", true);
        var review = Review.builder()
                .id(REVIEW)
                .workspaceId(WORKSPACE)
                .checks(checks)
                .build();
        when(reviews.lockByIdAndWorkspaceId(REVIEW, WORKSPACE)).thenReturn(Optional.of(review));

        assertThat(starts().start(WORKSPACE, REVIEW)).isTrue();
        assertThat(review.getStatus()).isEqualTo(ReviewStatus.RUNNING);
        assertThat(review.getChecks().path("startedAt").asString()).isEqualTo(NOW.toString());
        assertThat(review.getChecks().path("selectionComplete").asBoolean()).isTrue();
    }

    @Test
    void shouldRetainTheFirstStartTimeForAnAlreadyRunningReview() {
        var checks = JsonNodeFactory.instance
                .objectNode()
                .put("startedAt", NOW.minusSeconds(60).toString());
        var review = Review.builder()
                .id(REVIEW)
                .workspaceId(WORKSPACE)
                .status(ReviewStatus.RUNNING)
                .checks(checks)
                .build();
        when(reviews.lockByIdAndWorkspaceId(REVIEW, WORKSPACE)).thenReturn(Optional.of(review));

        assertThat(starts().start(WORKSPACE, REVIEW)).isTrue();
        assertThat(review.getChecks()).isEqualTo(checks);
        assertThat(review.getStatus()).isEqualTo(ReviewStatus.RUNNING);
    }

    @ParameterizedTest
    @EnumSource(
            value = ReviewStatus.class,
            names = {"COMPLETE", "PARTIAL", "FAILED", "CANCELLED"})
    void shouldNeverRestartATerminalReview(ReviewStatus status) {
        var review = Review.builder()
                .id(REVIEW)
                .workspaceId(WORKSPACE)
                .status(status)
                .build();
        when(reviews.lockByIdAndWorkspaceId(REVIEW, WORKSPACE)).thenReturn(Optional.of(review));

        assertThat(starts().start(WORKSPACE, REVIEW)).isFalse();
        assertThat(review.getStatus()).isEqualTo(status);
        assertThat(review.getChecks().has("startedAt")).isFalse();
    }

    @ParameterizedTest
    @EnumSource(
            value = ReviewStatus.class,
            names = {"QUEUED", "RUNNING"})
    void shouldLeaveACancelRequestedReviewForSettlement(ReviewStatus status) {
        var review = Review.builder()
                .id(REVIEW)
                .workspaceId(WORKSPACE)
                .status(status)
                .cancelRequested(true)
                .build();
        when(reviews.lockByIdAndWorkspaceId(REVIEW, WORKSPACE)).thenReturn(Optional.of(review));

        assertThat(starts().start(WORKSPACE, REVIEW)).isFalse();
        assertThat(review.getStatus()).isEqualTo(status);
    }

    @ParameterizedTest
    @CsvSource({
        "RUNNING, QUEUED",
        "QUEUED, QUEUED",
        "COMPLETE, COMPLETE",
        "PARTIAL, PARTIAL",
        "FAILED, FAILED",
        "CANCELLED, CANCELLED"
    })
    void shouldRequeueOnlyARunningReviewAndKeepItsFirstStart(ReviewStatus before, ReviewStatus after) {
        var checks = JsonNodeFactory.instance
                .objectNode()
                .put("startedAt", NOW.minusSeconds(60).toString());
        var review = Review.builder()
                .id(REVIEW)
                .workspaceId(WORKSPACE)
                .status(before)
                .checks(checks)
                .build();
        when(reviews.lockByIdAndWorkspaceId(REVIEW, WORKSPACE)).thenReturn(Optional.of(review));

        starts().requeue(WORKSPACE, REVIEW);

        assertThat(review.getStatus()).isEqualTo(after);
        assertThat(review.getChecks()).isEqualTo(checks);
    }

    @Test
    void shouldNotStartAReviewOutsideTheWorkspace() {
        when(reviews.lockByIdAndWorkspaceId(REVIEW, WORKSPACE)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> starts().start(WORKSPACE, REVIEW)).isInstanceOf(NoSuchElementException.class);
    }

    @Test
    void shouldNameThePauseOfTheToolBeforeARefusalOfTheWork() {
        var item = new ItemRef(WORKSPACE, 3, new ItemKind("scm.pull_request"), 5L, null, null);
        assertThat(starts().sourceWait(WORKSPACE, 3)).as("no item").isNull();

        when(items.find(WORKSPACE, 3)).thenReturn(Optional.of(item));
        assertThat(starts().sourceWait(WORKSPACE, 3)).isNull();

        when(items.refusedForNow(item)).thenReturn(true);
        assertThat(starts().sourceWait(WORKSPACE, 3)).isEqualTo(SourceWait.REFUSED);

        when(items.toolPaused(item)).thenReturn(true);
        assertThat(starts().sourceWait(WORKSPACE, 3)).isEqualTo(SourceWait.PAUSED);
    }

    private ReviewStartService starts() {
        var engines = mock(ReviewEngines.class);
        lenient().when(engines.pin(any())).thenReturn(true);
        return new ReviewStartService(
                reviews,
                engines,
                items,
                mock(ItemDescriptorRegistry.class),
                mock(ReviewOccasions.class),
                Clock.fixed(NOW, ZoneOffset.UTC),
                mock(ReviewFeedbackRepairs.class),
                mock(ReviewFreshness.class),
                mock(ReviewClosure.class),
                mock(ReviewItemRepository.class),
                mock(WorkspaceQueries.class),
                mock(PracticeReviewCoverageService.class));
    }
}
