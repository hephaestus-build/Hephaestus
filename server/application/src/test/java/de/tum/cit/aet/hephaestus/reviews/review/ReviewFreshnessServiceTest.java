package de.tum.cit.aet.hephaestus.reviews.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.reviews.result.ResultFreshness;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.review.model.ReviewPractice;
import de.tum.cit.aet.hephaestus.reviews.spi.Currentness;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentId;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.spi.CheckoutUnverifiedException;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import tools.jackson.databind.json.JsonMapper;

class ReviewFreshnessServiceTest extends BaseUnitTest {
    private static final long WORKSPACE = 17;
    private static final ItemRef ITEM = new ItemRef(WORKSPACE, 3, new ItemKind("scm.pull_request"), 5L, null, null);
    private static final ReviewAssignmentId PRACTICE = new ReviewAssignmentId(UUID.randomUUID(), 9, 3);

    @Mock
    private ReviewRepository reviews;

    @Mock
    private ReviewItemRepository items;

    @Mock
    private ReviewPracticeRepository practices;

    @Mock
    private ReviewInvocationFence fence;

    @Mock
    private ResultFreshness freshness;

    @Mock
    private ResultRepository results;

    @Mock
    private ProductItemQuery work;

    private ReviewFreshnessService service;

    @BeforeEach
    void aReviewWithOnePractice() {
        var id = PRACTICE.reviewId();
        when(reviews.findByIdAndWorkspaceId(id, WORKSPACE))
                .thenReturn(Optional.of(Review.builder()
                        .id(id)
                        .workspaceId(WORKSPACE)
                        .itemKind(ITEM.kind().value())
                        .build()));
        when(practices.findByWorkspaceIdAndReviewIdOrderByPracticeIdAsc(WORKSPACE, id))
                .thenReturn(List.of(ReviewPractice.builder()
                        .reviewId(id)
                        .workspaceId(WORKSPACE)
                        .practiceId(9)
                        .build()));
        when(work.find(WORKSPACE, 3)).thenReturn(Optional.of(ITEM));
        service = new ReviewFreshnessService(
                reviews,
                items,
                practices,
                fence,
                Clock.systemUTC(),
                JsonMapper.builder().build(),
                freshness,
                results,
                work);
    }

    @Test
    void shouldStopTheAttemptOnlyWhenTheSourcesCannotBeReadWhileTheProviderPausesTheTool() {
        found(Currentness.UNVERIFIABLE, "SOURCE_UNREAD");
        assertThat(service.startCurrentness(WORKSPACE, PRACTICE).currentness()).isEqualTo(Currentness.UNVERIFIABLE);

        when(work.toolPaused(ITEM)).thenReturn(true);

        assertThatThrownBy(() -> service.startCurrentness(WORKSPACE, PRACTICE))
                .isInstanceOf(CheckoutUnverifiedException.class)
                .hasMessage("The provider paused access to the tool");

        found(Currentness.CURRENT, null);
        assertThat(service.startCurrentness(WORKSPACE, PRACTICE).currentness()).isEqualTo(Currentness.CURRENT);
    }

    private void found(Currentness currentness, @Nullable String unreadReason) {
        when(freshness.check(anyLong(), anyLong(), any(), any(), any()))
                .thenReturn(new ResultFreshness.Check(currentness, Set.of(), Set.of(), unreadReason));
    }
}
