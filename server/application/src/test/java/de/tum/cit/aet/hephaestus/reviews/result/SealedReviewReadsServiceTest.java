package de.tum.cit.aet.hephaestus.reviews.result;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.practices.contract.Practices;
import de.tum.cit.aet.hephaestus.practices.contract.VersionFacts;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.review.BoardReviewAvailability;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.spi.AdmittedResultSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultCandidate;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultEvidence;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewVersionKind;
import de.tum.cit.aet.hephaestus.reviews.spi.SealedReviewReads.SealedBoardResult;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.SourceSuppressions;
import de.tum.cit.aet.hephaestus.work.spi.SubmittedVersions;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** An erasure that completes between a read's statements, which an integration test cannot place. */
class SealedReviewReadsServiceTest extends BaseUnitTest {
    private static final long WORKSPACE = 7L;
    private static final long ACCOUNT = 11L;
    private static final long ITEM = 13L;
    private static final long BOARD = 17L;
    private static final long PRACTICE_VERSION = 19L;

    private final UUID review = UUID.randomUUID();
    private final UUID row = UUID.randomUUID();
    private final UUID version = UUID.randomUUID();
    private final ResultRepository results = mock(ResultRepository.class);
    private final ResultProofMapper proof = mock(ResultProofMapper.class);
    private final ItemIndexService items = mock(ItemIndexService.class);
    private final SubmittedVersions versions = mock(SubmittedVersions.class);
    private final Removals removals = mock(Removals.class);
    private final SourceSuppressions sources = mock(SourceSuppressions.class);
    private final Practices practices = mock(Practices.class);
    private final ReviewRepository reviews = mock(ReviewRepository.class);
    private final BoardReviewAvailability availability = mock(BoardReviewAvailability.class);
    private final SealedReviewReadsService reads = new SealedReviewReadsService(
            results,
            proof,
            items,
            versions,
            removals,
            sources,
            mock(ProblemRepository.class),
            practices,
            reviews,
            availability);

    @BeforeEach
    void everyOtherCheckPasses() {
        var result = mock(Result.class);
        var origin = mock(Review.class);
        lenient().when(origin.getVersionKind()).thenReturn(ReviewVersionKind.SUBMITTED_VERSION);
        lenient().when(result.getReviewId()).thenReturn(review);
        lenient()
                .when(reviews.findByWorkspaceIdAndIdIn(WORKSPACE, Set.of(review)))
                .thenReturn(List.of(origin));
        lenient().when(result.getId()).thenReturn(row);
        lenient().when(result.getItemId()).thenReturn(ITEM);
        lenient().when(result.getItemVersion()).thenReturn(version.toString());
        lenient().when(result.isAdmissibleProof()).thenReturn(true);
        lenient().when(results.findOfOwnerReview(WORKSPACE, review, ACCOUNT)).thenReturn(List.of(result));
        lenient().when(results.findOfBoardReview(WORKSPACE, ITEM, review)).thenReturn(List.of(result));
        lenient().when(removals.held(eq(Removals.Held.RESULT), any())).thenReturn(Set.of());
        var item = new ItemRef(WORKSPACE, ITEM, new ItemKind(ItemKind.CAPTURED_BOARD), BOARD, null, null);
        lenient()
                .when(items.findSource(WORKSPACE, ItemKind.CAPTURED_BOARD, BOARD))
                .thenReturn(Optional.of(item));
        lenient()
                .when(items.findAllIndexed(WORKSPACE, List.of(ITEM)))
                .thenReturn(Map.of(ITEM, new ItemIndexService.IndexedItem(item, false)));
        lenient()
                .when(versions.states(eq(WORKSPACE), any()))
                .thenReturn(Map.of(new SubmittedVersions.Ref(BOARD, version), SubmittedVersions.State.AVAILABLE));
        lenient().when(result.getRecordedAt()).thenReturn(Instant.EPOCH);
        var candidate = mock(ResultCandidate.class);
        lenient().when(candidate.practiceVersionId()).thenReturn(PRACTICE_VERSION);
        lenient().when(candidate.evidence()).thenReturn(mock(ResultEvidence.class));
        lenient()
                .when(proof.snapshots(eq(WORKSPACE), any()))
                .thenReturn(Map.of(row, new AdmittedResultSnapshot(row, candidate, List.of())));
    }

    @Test
    void shouldReturnTheRowsThatAreStillStored() {
        lenient().when(results.findStoredIds(WORKSPACE, List.of(row))).thenReturn(List.of(row));

        assertThat(reads.forOwner(WORKSPACE, review, ACCOUNT))
                .extracting(AdmittedResultSnapshot::id)
                .containsExactly(row);
        assertThat(reads.forBoard(WORKSPACE, BOARD, review))
                .extracting(found -> found.result().id())
                .containsExactly(row);
    }

    /** The review keeps the name it was made with; a version from before names gives the practice's slug. */
    @ParameterizedTest
    @CsvSource({"Plan a fallback,Plan a fallback", ",clear-labels"})
    void shouldNameThePracticeAsTheVersionThatMadeTheResultDid(@Nullable String title, String expected) {
        lenient().when(results.findStoredIds(WORKSPACE, List.of(row))).thenReturn(List.of(row));
        when(practices.versions(WORKSPACE, Set.of(PRACTICE_VERSION)))
                .thenReturn(Map.of(
                        PRACTICE_VERSION,
                        new VersionFacts(
                                PRACTICE_VERSION,
                                5,
                                "clear-labels",
                                1,
                                title,
                                PRACTICE_VERSION,
                                PRACTICE_VERSION,
                                null,
                                null,
                                null,
                                null)));

        assertThat(reads.forBoard(WORKSPACE, BOARD, review))
                .extracting(SealedBoardResult::practiceName)
                .containsExactly(expected);
    }

    @Test
    void shouldReturnNothingOfTheBoardWhileItsSourceIsSuppressed() {
        lenient().when(results.findStoredIds(WORKSPACE, List.of(row))).thenReturn(List.of(row));
        when(sources.suppressed(WORKSPACE, ItemKind.CAPTURED_BOARD, Set.of(BOARD)))
                .thenReturn(Set.of(BOARD));

        assertThat(reads.forBoard(WORKSPACE, BOARD, review)).isEmpty();
    }

    @Test
    void shouldReturnNothingWhenAnErasureDeletedARowAndCompletedAfterTheRowsWereRead() {
        lenient().when(results.findStoredIds(WORKSPACE, List.of(row))).thenReturn(List.of());

        assertThat(reads.forOwner(WORKSPACE, review, ACCOUNT)).isEmpty();
        assertThat(reads.forBoard(WORKSPACE, BOARD, review)).isEmpty();
    }
}
