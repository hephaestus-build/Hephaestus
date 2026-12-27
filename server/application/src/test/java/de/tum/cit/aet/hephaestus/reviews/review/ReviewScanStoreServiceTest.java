package de.tum.cit.aet.hephaestus.reviews.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.spi.HistoryCustody;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeLevel;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeQueries;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeQueries.PracticeVersionFacts;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.review.model.ReviewItem;
import de.tum.cit.aet.hephaestus.reviews.review.model.ReviewPractice;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentId;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewItemState;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewPracticeStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRuntimeQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ScanListedItem;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.contract.ScanFiles;
import de.tum.cit.aet.hephaestus.work.contract.WorkItems;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemVersion;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.json.JsonMapper;

class ReviewScanStoreServiceTest extends BaseUnitTest {
    private static final Instant NOW = Instant.parse("2026-10-14T10:00:00Z");
    private final JsonMapper json = new JsonMapper();
    private final ReviewRepository reviews = mock(ReviewRepository.class);
    private final ReviewPracticeRepository practices = mock(ReviewPracticeRepository.class);
    private final ReviewItemRepository items = mock(ReviewItemRepository.class);
    private final ReuseCandidateQuery candidates = mock(ReuseCandidateQuery.class);
    private final ReviewPracticeQueries versions = mock(ReviewPracticeQueries.class);
    private final ItemIndexService index = mock(ItemIndexService.class);
    private final Review review = Review.builder()
            .id(UUID.randomUUID())
            .workspaceId(1)
            .itemId(10L)
            .kind(ReviewKind.SCAN)
            .status(ReviewStatus.RUNNING)
            .inventoryReceipt(json.createObjectNode().put("complete", true))
            .build();

    private ReviewScanStoreService service() {
        return new ReviewScanStoreService(
                reviews,
                practices,
                items,
                candidates,
                mock(ReviewAssignmentQuery.class),
                mock(ResultRepository.class),
                index,
                mock(ScanFiles.class),
                Clock.fixed(NOW, ZoneOffset.UTC),
                new ReviewSnapshotQueryService(
                        reviews, practices, versions, mock(ProductItemQuery.class), mock(WorkItems.class), json),
                mock(ReviewRuntimeQuery.class),
                new ReviewItemCustody(mock(ReviewItemCopiedIdentityRepository.class), json));
    }

    @Test
    void shouldListOnlyIndexedFilesOfThePinnedKindAndRepository() {
        var practice = ReviewPractice.builder()
                .practiceId(2)
                .practiceVersionId(4L)
                .level(PracticeLevel.MEMBER)
                .build();
        when(reviews.lockByIdAndWorkspaceId(review.getId(), 1)).thenReturn(Optional.of(review));
        when(practices.findByWorkspaceIdAndReviewIdAndPracticeId(1, review.getId(), 2))
                .thenReturn(Optional.of(practice));
        var definition = json.createObjectNode();
        definition.putObject("scan").put("itemKind", "scm.file");
        var pin = new PracticeVersionFacts(1, 4, 2, "p", 1, "Practice", "digest", 4, definition);
        when(versions.versions(1, Set.of(4L))).thenReturn(Map.of(4L, pin));
        var file = new ItemRef(1, 3, new ItemKind("scm.file"), null, 10L, "A.java");
        var version = new ItemVersion("file:v1", null);
        var store = service();
        for (var outside : List.of(
                new ItemRef(1, 3, file.kind(), null, 11L, "A.java"),
                new ItemRef(1, 3, new ItemKind("scm.repository"), null, 10L, "A.java"),
                new ItemRef(2, 3, file.kind(), null, 10L, "A.java"))) {
            when(index.findAll(1, List.of(3L))).thenReturn(Map.of(3L, outside));
            for (var supplied : List.of(file, outside)) {
                assertThatThrownBy(() ->
                                store.list(1, review.getId(), 2, List.of(new ScanListedItem(supplied, version)), false))
                        .isInstanceOf(IllegalArgumentException.class);
            }
        }
        when(index.findAll(1, List.of(3L))).thenReturn(Map.of(3L, file));
        definition.putObject("scan").put("itemKind", "scm.repository");
        var other = new PracticeVersionFacts(1, 4, 2, "p", 1, "Practice", "digest", 4, definition);
        when(versions.versions(1, Set.of(4L))).thenReturn(Map.of(4L, other));
        var listed = List.of(new ScanListedItem(file, version));
        assertThatThrownBy(() -> store.list(1, review.getId(), 2, listed, false))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(items);
        when(versions.versions(1, Set.of(4L))).thenReturn(Map.of(4L, pin));
        store.list(1, review.getId(), 2, listed, true);
        verify(items).save(any(ReviewItem.class));
    }

    /** Listed as withheld, so the scan reads as partial and not as one without files for the practice. */
    @Test
    void shouldListTheFilesOfAWithheldPracticeAsWithheldForItsReason() {
        var practice = ReviewPractice.builder()
                .practiceId(2)
                .practiceVersionId(4L)
                .level(PracticeLevel.MEMBER)
                .build();
        practice.withhold("MODEL_PURPOSE_UNKNOWN");
        when(reviews.lockByIdAndWorkspaceId(review.getId(), 1)).thenReturn(Optional.of(review));
        when(practices.findByWorkspaceIdAndReviewIdAndPracticeId(1, review.getId(), 2))
                .thenReturn(Optional.of(practice));
        var definition = json.createObjectNode();
        definition.putObject("scan").put("itemKind", "scm.file");
        when(versions.versions(1, Set.of(4L)))
                .thenReturn(Map.of(4L, new PracticeVersionFacts(1, 4, 2, "p", 1, "Practice", "digest", 4, definition)));
        var file = new ItemRef(1, 3, new ItemKind("scm.file"), null, 10L, "A.java");
        when(index.findAll(1, List.of(3L))).thenReturn(Map.of(3L, file));

        service().list(1, review.getId(), 2, List.of(new ScanListedItem(file, new ItemVersion("file:v1", null))), true);

        var listed = ArgumentCaptor.forClass(ReviewItem.class);
        verify(items).save(listed.capture());
        assertThat(listed.getValue().getState()).isEqualTo(ReviewItemState.WITHHELD);
        assertThat(listed.getValue().getReason()).isEqualTo("MODEL_PURPOSE_UNKNOWN");
        // The mocked count is zero, as for a practice whose patterns match no file: it stays withheld.
        assertThat(practice.getItemsListed()).isZero();
        assertThat(practice.getStatus()).isEqualTo(ReviewPracticeStatus.WITHHELD);
    }

    private ReviewItem member(long id) {
        return ReviewItem.builder()
                .workspaceId(1)
                .reviewId(review.getId())
                .practiceId(2)
                .itemId(id)
                .itemVersion("file:v1")
                .build();
    }

    @Test
    void shouldAttemptAMissOnlyOnce() {
        var member = member(3);
        var id = new ReviewAssignmentId(review.getId(), 2, 3);
        when(reviews.lockByIdAndWorkspaceId(review.getId(), 1)).thenReturn(Optional.of(review));
        when(items.lockAssignment(1, review.getId(), 2, 3)).thenReturn(Optional.of(member));
        when(candidates.find(1, id)).thenReturn(Optional.empty());

        var service = service();
        assertThat(service.reuse(1, id)).isEmpty();
        assertThat(service.reuse(1, id)).isEmpty();

        assertThat(member.getState()).isEqualTo(ReviewItemState.LISTED);
        var detail = member.getDetail();
        assertThat(detail).isNotNull();
        assertThat(detail.path("reuseAttempted").asBoolean()).isTrue();
        verify(candidates, times(1)).find(1, id);
    }

    @Test
    void shouldPreserveReusedMembershipAfterAnotherAttempt() {
        var member = member(4);
        var id = new ReviewAssignmentId(review.getId(), 2, 4);
        var resultId = UUID.randomUUID();
        when(reviews.lockByIdAndWorkspaceId(review.getId(), 1)).thenReturn(Optional.of(review));
        when(items.lockAssignment(1, review.getId(), 2, 4)).thenReturn(Optional.of(member));
        when(candidates.find(1, id))
                .thenReturn(Optional.of(new ReuseCandidateQuery.ReusableResult(
                        Result.builder().id(resultId).build(),
                        new HistoryCustody(true, false, List.of(), List.of(), List.of()))));

        var service = service();
        assertThat(service.reuse(1, id)).contains(resultId);
        assertThat(service.reuse(1, id)).contains(resultId);

        assertThat(member.getState()).isEqualTo(ReviewItemState.REUSED);
        assertThat(member.getResultId()).isEqualTo(resultId);
        verify(candidates, times(1)).find(1, id);
    }
}
