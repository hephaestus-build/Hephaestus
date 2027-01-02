package de.tum.cit.aet.hephaestus.reviews.history;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.ai.models.spi.ConversationContextShare;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemIndexService;
import de.tum.cit.aet.hephaestus.context.entities.items.contract.OpenableItems;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.FoundBy;
import de.tum.cit.aet.hephaestus.context.queries.ItemRefDTO;
import de.tum.cit.aet.hephaestus.platform.persistence.MaintenanceBarrierRepository;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CurrentDeveloperLookup;
import de.tum.cit.aet.hephaestus.reviews.history.dto.ReviewRefDTO;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestTransactions;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.runs.ItemEventState;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewLiveQueryService;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.runs.RunSummaries;
import de.tum.cit.aet.hephaestus.reviews.runs.dto.ItemEventDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.dto.ReviewLiveDTO;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.ToolManifests;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import tools.jackson.databind.json.JsonMapper;

class OwnItemReviewsTest extends BaseUnitTest {
    private static final long WORKSPACE = 11;
    private static final long ITEM = 21;
    private static final long DEVELOPER = 31;
    private static final Instant OCCURRED_AT = Instant.parse("2026-10-23T08:00:00Z");
    private final ReviewLiveQueryService live = mock(ReviewLiveQueryService.class);
    private final UUID reviewId = UUID.randomUUID();
    private final ItemReviews query = mock(ItemReviews.class);
    private final ReviewSummaryQueryService reviews = mock(ReviewSummaryQueryService.class);
    private final RunSummaries history = mock(RunSummaries.class);
    private final CurrentDeveloperLookup developer = mock(CurrentDeveloperLookup.class);
    private final OpenableItems work = mock(OpenableItems.class);
    private final OwnItemReviews service = new OwnItemReviews(
            query,
            reviews,
            mock(ReviewRepository.class),
            developer,
            ToolManifests.all(),
            live,
            history,
            new ReviewRequestTransactions(
                    mock(ConversationContextShare.class),
                    mock(ItemIndexService.class),
                    mock(OwnerScope.class),
                    mock(MaintenanceBarrierRepository.class)),
            work);

    @ParameterizedTest
    @CsvSource({
        "github.pull_request, opened, Opened",
        "github.pull_request, github.retired, Activity recorded",
        "legacy.work, opened, Activity recorded"
    })
    void shouldSerializeTheCatalogLabelOrNeutralFallbackWithoutChangingEventFacts(
            String kind, String eventName, String expectedLabel) {
        givenReview(kind, true);
        accessible();
        when(query.events(WORKSPACE, ITEM, PageRequest.ofSize(100)))
                .thenReturn(new PageImpl<>(List.of(event(eventName))));

        var response = new JsonMapper().valueToTree(service.own(WORKSPACE, ITEM, reviewId));

        var shown = response.path("events").path(0);
        assertThat(shown.path("displayName").asString()).isEqualTo(expectedLabel);
        assertThat(shown.path("name").asString()).isEqualTo(eventName);
        assertThat(shown.path("occurredAt").asString()).isEqualTo(OCCURRED_AT.toString());
    }

    /** Who only requested the review sees that it exists, and not what happened on the work. */
    @Test
    void shouldShowNoEventsToAPersonWhoOnlyRequestedTheReview() {
        givenReview("github.pull_request", false);
        accessible();

        var trace = service.own(WORKSPACE, ITEM, reviewId);

        assertThat(trace.review().id()).isEqualTo(reviewId);
        assertThat(trace.events()).isEmpty();
        verify(query, never()).events(anyLong(), anyLong(), any());
    }

    @Test
    void shouldRefuseAReviewThatTheLiveReadRefuses() {
        givenReview("github.pull_request", true);
        when(live.requireOwn(WORKSPACE, ITEM, reviewId, DEVELOPER))
                .thenThrow(new EntityNotFoundException("Review", reviewId.toString()));

        assertThatThrownBy(() -> service.own(WORKSPACE, ITEM, reviewId)).isInstanceOf(EntityNotFoundException.class);
        assertThatThrownBy(() -> service.followed(WORKSPACE, ITEM, reviewId))
                .isInstanceOf(EntityNotFoundException.class);
        verifyNoInteractions(history);
    }

    private void accessible() {
        var opening = mock(OpenableItems.Opening.class);
        when(work.open(WORKSPACE, DEVELOPER, List.of(ITEM))).thenReturn(opening);
        when(opening.items()).thenReturn(Set.of(ITEM));
        when(opening.recheck()).thenReturn(Set.of(ITEM));
    }

    private void givenReview(String kind, boolean involved) {
        var item = new ItemRefDTO(Long.toString(ITEM), kind, null, null, ProviderReference.UNAVAILABLE);
        var review = mock(Review.class);
        when(query.requireItem(WORKSPACE, ITEM)).thenReturn(item);
        when(reviews.require(WORKSPACE, reviewId)).thenReturn(review);
        when(reviews.ownRef(review))
                .thenReturn(new ReviewRefDTO(
                        reviewId,
                        ReviewKind.ITEM,
                        item,
                        null,
                        ReviewOrigin.EVENT,
                        ReviewStatus.COMPLETE,
                        OCCURRED_AT,
                        OCCURRED_AT,
                        null));
        when(developer.currentDeveloperIdElseThrow()).thenReturn(DEVELOPER);
        when(live.requireOwn(WORKSPACE, ITEM, reviewId, DEVELOPER))
                .thenReturn(new ReviewLiveQueryService.OwnState(
                        new ReviewLiveDTO(ReviewStatus.RUNNING, false, null, List.of(), List.of()), involved));
    }

    private ItemEventDTO event(String name) {
        return new ItemEventDTO(
                UUID.randomUUID(),
                Long.toString(ITEM),
                name,
                "v1",
                OCCURRED_AT,
                FoundBy.WEBHOOK,
                ItemEventState.RECORDED,
                null,
                null,
                null,
                null);
    }
}
