package de.tum.cit.aet.hephaestus.reviews.runs.trace;

import static de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckTestFixtures.facts;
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
import de.tum.cit.aet.hephaestus.context.entities.items.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.PullRequestItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.FoundBy;
import de.tum.cit.aet.hephaestus.context.queries.ItemRefDTO;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.reviews.checks.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CurrentDeveloperLookup;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.EvidenceAuthorization;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.runs.ItemEventState;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewLiveQueryService;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewOccasionRepository;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewRequestTransactions;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewSummaryQueryService;
import de.tum.cit.aet.hephaestus.reviews.runs.RunSummaries;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckPresentation;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckRepository;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckViewQuery;
import de.tum.cit.aet.hephaestus.reviews.runs.dto.ItemEventDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.dto.ReviewLiveDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.dto.ReviewRefDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.model.Review;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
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

class OwnItemTraceQueryServiceTest extends BaseUnitTest {
    private static final long WORKSPACE = 11;
    private static final long ITEM = 21;
    private static final long DEVELOPER = 31;
    private static final Instant OCCURRED_AT = Instant.parse("2026-10-23T08:00:00Z");
    private final ReviewLiveQueryService live = mock(ReviewLiveQueryService.class);
    private final UUID reviewId = UUID.randomUUID();
    private final ItemTraceQueryService query = mock(ItemTraceQueryService.class);
    private final ReviewSummaryQueryService reviews = mock(ReviewSummaryQueryService.class);
    private final CheckRepository checks = mock(CheckRepository.class);
    private final CheckViewQuery views = mock(CheckViewQuery.class);
    private final CheckPresentation presentation = mock(CheckPresentation.class);
    private final CurrentDeveloperLookup developer = mock(CurrentDeveloperLookup.class);
    private final EvidenceAuthorization authorization = mock(EvidenceAuthorization.class);
    private final RunSummaries history = mock(RunSummaries.class);
    private final OwnItemTraceQueryService service = new OwnItemTraceQueryService(
            query,
            reviews,
            checks,
            views,
            presentation,
            developer,
            authorization,
            new ItemDescriptorRegistry(List.of(new PullRequestItemDescriptor())),
            live,
            history,
            new ReviewRequestTransactions(
                    mock(ConversationContextShare.class),
                    mock(ItemIndexService.class),
                    mock(OwnerScope.class),
                    mock(ReviewOccasionRepository.class)));

    @Test
    void shouldCheckEvidenceBeforeShowingAnswersOfAnOpenReview() {
        var ref = givenReview("github.pull_request", ReviewOrigin.EVENT, DEVELOPER, List.of(check(DEVELOPER, ITEM)));
        when(reviews.ownRef(any(Review.class))).thenReturn(ref);
        when(live.requireOwn(WORKSPACE, ITEM, reviewId, DEVELOPER))
                .thenReturn(new ReviewLiveQueryService.OwnState(
                        new ReviewLiveDTO(ReviewStatus.RUNNING, false, null, List.of()), Set.of(1L)));

        when(history.ownSummary(any(), anyLong(), any(), any()))
                .thenReturn(new RunSummaries.Summary(List.of(), List.of()));
        var found = check(DEVELOPER, ITEM);
        when(checks.ownItemAnswers(WORKSPACE, reviewId, ITEM, DEVELOPER, new Long[] {1L}))
                .thenReturn(List.of(found));
        when(authorization.permitsAll(WORKSPACE, facts(List.of(found)), SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY))
                .thenReturn(Set.of());
        var trace = service.followed(WORKSPACE, reviewId);

        assertThat(trace.checks()).isEmpty();
        assertThat(trace.events()).isEmpty();
        verify(authorization).permitsAll(WORKSPACE, facts(List.of(found)), SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY);
        verify(query, never()).events(anyLong(), anyLong(), any());
    }

    @ParameterizedTest
    @CsvSource({
        "github.pull_request, github.pull_request.opened, Opened",
        "github.pull_request, github.pull_request.retired, Activity recorded",
        "legacy.work, github.pull_request.opened, Activity recorded"
    })
    void shouldSerializeTheCatalogLabelOrNeutralFallbackWithoutChangingEventFacts(
            String kind, String eventName, String expectedLabel) {
        var own = check(DEVELOPER, ITEM);
        var permitted = Set.of(own.getId());
        var review = givenReview(kind, ReviewOrigin.EVENT, DEVELOPER, List.of(own));
        when(authorization.permitsAll(WORKSPACE, facts(List.of(own)), SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY))
                .thenReturn(permitted);
        givenProjection(review, List.of(own), permitted);
        when(query.events(WORKSPACE, ITEM, PageRequest.ofSize(100)))
                .thenReturn(new PageImpl<>(List.of(event(eventName))));

        var memberResponse = new JsonMapper().valueToTree(service.own(WORKSPACE, ITEM, reviewId));

        var shown = memberResponse.path("events").path(0);
        assertThat(shown.path("displayName").isString()).isTrue();
        assertThat(shown.path("displayName").asString()).isEqualTo(expectedLabel);
        assertThat(shown.path("name").asString()).isEqualTo(eventName);
        assertThat(shown.path("occurredAt").asString()).isEqualTo(OCCURRED_AT.toString());
    }

    @Test
    void shouldAuthorizeOnlyTheCurrentDevelopersResultsForTheRequestedItem() {
        var own = check(DEVELOPER, ITEM);
        givenReview(
                "github.pull_request",
                ReviewOrigin.EVENT,
                DEVELOPER,
                List.of(own, check(DEVELOPER + 1, ITEM), check(DEVELOPER, ITEM + 1)));
        var permitted = Set.of(own.getId());
        when(authorization.permitsAll(WORKSPACE, facts(List.of(own)), SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY))
                .thenReturn(permitted);
        when(views.views(WORKSPACE, facts(List.of(own)))).thenReturn(List.of());
        when(presentation.lists(WORKSPACE, List.of(), permitted)).thenReturn(List.of());
        when(query.events(WORKSPACE, ITEM, PageRequest.ofSize(100))).thenReturn(new PageImpl<>(List.of()));

        assertThat(service.own(WORKSPACE, ITEM, reviewId).events()).isEmpty();

        verify(authorization).permitsAll(WORKSPACE, facts(List.of(own)), SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY);
        verify(query).requireItem(WORKSPACE, ITEM);
        verify(reviews).require(WORKSPACE, reviewId);
    }

    @Test
    void shouldKeepAnOwnEventReviewReadableWithoutItsResultsAndEventsWhenItsEvidenceIsNotPermitted() {
        var own = check(DEVELOPER, ITEM);
        var review = givenReview("github.pull_request", ReviewOrigin.EVENT, DEVELOPER, List.of(own));
        when(authorization.permitsAll(WORKSPACE, facts(List.of(own)), SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY))
                .thenReturn(Set.of());
        givenProjection(review, List.of(), Set.of());

        var response = new JsonMapper().valueToTree(service.own(WORKSPACE, ITEM, reviewId));

        assertThat(response.path("review").path("origin").asString()).isEqualTo("EVENT");
        assertThat(response.path("events").size()).isZero();
        assertThat(response.path("checks").size()).isZero();
        verify(query, never()).events(anyLong(), anyLong(), any());
    }

    @Test
    void shouldRefuseAnotherDevelopersEventReview() {
        givenReview("github.pull_request", ReviewOrigin.EVENT, DEVELOPER, List.of(check(DEVELOPER + 1, ITEM)));
        when(authorization.permitsAll(WORKSPACE, List.of(), SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY))
                .thenReturn(Set.of());

        assertThatThrownBy(() -> service.own(WORKSPACE, ITEM, reviewId)).isInstanceOf(EntityNotFoundException.class);
        verifyNoInteractions(views, presentation);
    }

    @Test
    void shouldKeepAnOwnRequestedReviewReadableWithoutExposingEventsWhenItHasNoVisibleCheck() {
        var review = givenReview("github.pull_request", ReviewOrigin.REQUEST, DEVELOPER, List.of());
        when(authorization.permitsAll(WORKSPACE, List.of(), SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY))
                .thenReturn(Set.of());
        givenProjection(review, List.of(), Set.of());

        var response = new JsonMapper().valueToTree(service.own(WORKSPACE, ITEM, reviewId));

        assertThat(response.path("review").path("origin").asString()).isEqualTo("REQUEST");
        assertThat(response.path("events").size()).isZero();
        assertThat(response.path("checks").size()).isZero();
    }

    @Test
    void shouldRefuseAnotherDevelopersRequestedReviewWithoutVisibleChecks() {
        givenReview("github.pull_request", ReviewOrigin.REQUEST, DEVELOPER + 1, List.of());
        when(authorization.permitsAll(WORKSPACE, List.of(), SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY))
                .thenReturn(Set.of());

        assertThatThrownBy(() -> service.own(WORKSPACE, ITEM, reviewId)).isInstanceOf(EntityNotFoundException.class);
        verifyNoInteractions(views, presentation);
    }

    private ReviewRefDTO givenReview(String kind, ReviewOrigin origin, long requester, List<ReviewCheck> rows) {
        var item = new ItemRefDTO(Long.toString(ITEM), kind, null, null, ProviderReference.UNAVAILABLE);
        var review = Review.builder()
                .id(reviewId)
                .workspaceId(WORKSPACE)
                .itemId(ITEM)
                .kind(ReviewKind.ITEM)
                .origin(origin)
                .requestedById(origin == ReviewOrigin.REQUEST ? requester : null)
                .build();
        when(query.requireItem(WORKSPACE, ITEM)).thenReturn(item);
        when(reviews.require(WORKSPACE, reviewId)).thenReturn(review);
        when(developer.currentDeveloperIdElseThrow()).thenReturn(DEVELOPER);
        when(checks.findByWorkspaceIdAndReviewIdOrderByRecordedAtAscIdAsc(WORKSPACE, reviewId))
                .thenReturn(rows);
        return new ReviewRefDTO(
                reviewId, ReviewKind.ITEM, item, null, origin, ReviewStatus.COMPLETE, OCCURRED_AT, OCCURRED_AT, null);
    }

    private void givenProjection(ReviewRefDTO review, List<ReviewCheck> visible, Set<UUID> permitted) {
        when(reviews.ownRef(any(Review.class))).thenReturn(review);
        when(views.views(WORKSPACE, facts(visible))).thenReturn(List.of());
        when(presentation.lists(WORKSPACE, List.of(), permitted)).thenReturn(List.of());
    }

    private ReviewCheck check(long account, long itemId) {
        return ReviewCheck.builder()
                .id(UUID.randomUUID())
                .workspaceId(WORKSPACE)
                .reviewId(reviewId)
                .itemId(itemId)
                .aboutAccountId(account)
                .aboutRole("AUTHOR")
                .build();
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
