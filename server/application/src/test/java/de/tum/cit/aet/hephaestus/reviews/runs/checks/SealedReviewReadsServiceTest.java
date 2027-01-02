package de.tum.cit.aet.hephaestus.reviews.runs.checks;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.entities.items.ItemIndexService;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SourceSuppressions;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SubmittedVersions;
import de.tum.cit.aet.hephaestus.learning.contract.Practices;
import de.tum.cit.aet.hephaestus.learning.contract.VersionFacts;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.reviews.checks.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckCandidate;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckEvidence;
import de.tum.cit.aet.hephaestus.reviews.findings.CheckProofMapper;
import de.tum.cit.aet.hephaestus.reviews.findings.ProblemRepository;
import de.tum.cit.aet.hephaestus.reviews.findings.spi.AdmittedCheckSnapshot;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewVersionKind;
import de.tum.cit.aet.hephaestus.reviews.runs.BoardReviewAvailability;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.runs.model.Review;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.SealedReviewReads.SealedBoardCheck;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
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
    private static final long ITEM = 13L;
    private static final long BOARD = 17L;
    private static final long PRACTICE_VERSION = 19L;

    private final UUID review = UUID.randomUUID();
    private final UUID row = UUID.randomUUID();
    private final UUID version = UUID.randomUUID();
    private final CheckRepository checks = mock(CheckRepository.class);
    private final CheckProofMapper proof = mock(CheckProofMapper.class);
    private final ItemIndexService items = mock(ItemIndexService.class);
    private final SubmittedVersions versions = mock(SubmittedVersions.class);
    private final Removals removals = mock(Removals.class);
    private final SourceSuppressions sources = mock(SourceSuppressions.class);
    private final Practices practices = mock(Practices.class);
    private final ReviewRepository reviews = mock(ReviewRepository.class);
    private final BoardReviewAvailability availability = mock(BoardReviewAvailability.class);
    private final SealedReviewReadsService reads = new SealedReviewReadsService(
            checks,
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
        var check = mock(ReviewCheck.class);
        var origin = mock(Review.class);
        lenient().when(origin.getVersionKind()).thenReturn(ReviewVersionKind.SUBMITTED_VERSION);
        lenient().when(check.getReviewId()).thenReturn(review);
        lenient()
                .when(reviews.findByWorkspaceIdAndIdIn(WORKSPACE, Set.of(review)))
                .thenReturn(List.of(origin));
        lenient().when(check.getId()).thenReturn(row);
        lenient().when(check.getItemId()).thenReturn(ITEM);
        lenient().when(check.getRevision()).thenReturn(version.toString());
        lenient().when(check.isAdmissibleProof()).thenReturn(true);
        lenient().when(checks.findOfBoardReview(WORKSPACE, ITEM, review)).thenReturn(List.of(check));
        lenient().when(removals.held(eq(Removals.Held.CHECK), any())).thenReturn(Set.of());
        var item = new ItemRef(WORKSPACE, ITEM, new ItemKind(ItemKind.CAPTURED_BOARD), null);
        lenient()
                .when(items.findSubmission(WORKSPACE, ItemKind.CAPTURED_BOARD, BOARD))
                .thenReturn(Optional.of(item));
        lenient()
                .when(items.findAllIndexed(WORKSPACE, List.of(ITEM)))
                .thenReturn(Map.of(ITEM, new ItemIndexService.IndexedItem(item, false)));
        lenient()
                .when(versions.states(eq(WORKSPACE), any()))
                .thenReturn(Map.of(new SubmittedVersions.Ref(BOARD, version), SubmittedVersions.State.AVAILABLE));
        lenient().when(check.getRecordedAt()).thenReturn(Instant.EPOCH);
        var candidate = mock(CheckCandidate.class);
        lenient().when(candidate.practiceVersionId()).thenReturn(PRACTICE_VERSION);
        lenient().when(candidate.evidence()).thenReturn(mock(CheckEvidence.class));
        lenient()
                .when(proof.snapshots(eq(WORKSPACE), any()))
                .thenReturn(Map.of(row, new AdmittedCheckSnapshot(row, candidate, List.of())));
    }

    /** The review keeps the name it was made with; a version from before names gives the practice's slug. */
    @ParameterizedTest
    @CsvSource({"Plan a fallback,Plan a fallback", ",clear-labels"})
    void shouldNameThePracticeAsTheVersionThatMadeTheResultDid(@Nullable String title, String expected) {
        lenient().when(checks.findStoredIds(WORKSPACE, List.of(row))).thenReturn(List.of(row));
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
                                null)));

        assertThat(reads.forBoard(WORKSPACE, BOARD, review))
                .extracting(SealedBoardCheck::practiceName)
                .containsExactly(expected);
    }

    @Test
    void shouldReturnNothingOfTheBoardWhileItsSourceIsSuppressed() {
        lenient().when(checks.findStoredIds(WORKSPACE, List.of(row))).thenReturn(List.of(row));
        when(sources.suppressed(WORKSPACE, ItemKind.CAPTURED_BOARD, Set.of(BOARD)))
                .thenReturn(Set.of(BOARD));

        assertThat(reads.forBoard(WORKSPACE, BOARD, review)).isEmpty();
    }
}
