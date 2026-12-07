package de.tum.cit.aet.hephaestus.practices.reviewoutput;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.integration.core.api.ItemRefDTO;
import de.tum.cit.aet.hephaestus.practices.model.Result;
import de.tum.cit.aet.hephaestus.practices.result.ResultRepository;
import de.tum.cit.aet.hephaestus.practices.result.dto.ElementAnchorDTO;
import de.tum.cit.aet.hephaestus.practices.review.ReviewContentStates;
import de.tum.cit.aet.hephaestus.practices.review.TeamReviewQueryService;
import de.tum.cit.aet.hephaestus.practices.review.model.Review;
import de.tum.cit.aet.hephaestus.practices.reviewoutput.TeamReviewOutputRepository.Change;
import de.tum.cit.aet.hephaestus.practices.reviewoutput.TeamReviewOutputRepository.PairResult;
import de.tum.cit.aet.hephaestus.practices.reviewoutput.dto.ReviewProblemDTO;
import de.tum.cit.aet.hephaestus.practices.spi.Comparison;
import de.tum.cit.aet.hephaestus.practices.spi.Currentness;
import de.tum.cit.aet.hephaestus.practices.spi.ProblemBaselineState;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewVersionKind;
import de.tum.cit.aet.hephaestus.practices.spi.Severity;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.InjectMocks;
import org.mockito.Mock;

class TeamReviewOutputServiceTest extends BaseUnitTest {
    private static final long WORKSPACE = 1L;
    private static final long MEMBER = 2L;
    private static final UUID REVIEW = UUID.randomUUID();
    private static final UUID BASELINE = UUID.randomUUID();
    private static final UUID RESULT = UUID.randomUUID();
    private static final UUID PRIOR_RESULT = UUID.randomUUID();

    @Mock
    private TeamReviewQueryService teamReviews;

    @Mock
    private TeamReviewOutputRepository output;

    @Mock
    private ResultRepository results;

    @Mock
    private ReviewResultQueryService presentation;

    @Mock
    private ReviewContentStates contentStates;

    @InjectMocks
    private TeamReviewOutputService service;

    @Test
    void shouldKeepTheProblemAnchorWhenATeamMemberComparesReviews() {
        var current = closedReview(REVIEW);
        var baseline = closedReview(BASELINE);
        when(teamReviews.readable(WORKSPACE, REVIEW, MEMBER)).thenReturn(current);
        when(teamReviews.findReadable(WORKSPACE, BASELINE, MEMBER)).thenReturn(Optional.of(baseline));
        when(contentStates.unavailable(WORKSPACE, List.of(current, baseline))).thenReturn(Set.of());
        when(output.findBaseline(WORKSPACE, REVIEW)).thenReturn(Optional.of(BASELINE));
        var currentPair = pair(RESULT);
        var priorPair = pair(PRIOR_RESULT);
        when(output.findFirst(WORKSPACE, REVIEW, Integer.MAX_VALUE)).thenReturn(List.of(currentPair));
        when(output.findFirst(WORKSPACE, BASELINE, Integer.MAX_VALUE)).thenReturn(List.of(priorPair));
        var prior = mock(Result.class);
        when(prior.getId()).thenReturn(PRIOR_RESULT);
        when(prior.isAdmissibleProof()).thenReturn(true);
        when(results.findPreviousComparable(WORKSPACE, RESULT)).thenReturn(Optional.of(prior));
        var problemId = UUID.randomUUID();
        var priorProblemId = UUID.randomUUID();
        var change = mock(Change.class);
        when(change.getResultId()).thenReturn(RESULT);
        when(change.getPriorResultId()).thenReturn(PRIOR_RESULT);
        when(change.getProblemId()).thenReturn(problemId);
        when(change.getPriorProblemId()).thenReturn(priorProblemId);
        when(change.getComparison()).thenReturn(ProblemBaselineState.UNCHANGED.name());
        when(output.findChanges(WORKSPACE, Set.of(RESULT), Set.of(PRIOR_RESULT)))
                .thenReturn(List.of(change));
        var anchor = new ElementAnchorDTO("version", "main", "10:1", "sticky", "Returns");
        var problem = new ReviewProblemDTO(
                problemId,
                RESULT,
                REVIEW,
                new ItemRefDTO("1", "team.board", null, null, "Board", null, null, null, null, null),
                "cup-return",
                "Cup return",
                null,
                Severity.MAJOR,
                "The board does not name a counter.",
                "main",
                1,
                1,
                null,
                "team.work.elements",
                anchor,
                false,
                Currentness.CURRENT,
                null,
                null,
                null,
                null,
                null,
                Instant.EPOCH);
        when(presentation.memberProblems(WORKSPACE, Set.of(problemId))).thenReturn(Map.of(problemId, problem));

        var comparison = service.compare(WORKSPACE, REVIEW, BASELINE, MEMBER);

        assertThat(comparison.comparison()).isEqualTo(Comparison.COMPARABLE);
        assertThat(comparison.problems()).singleElement().satisfies(compared -> {
            assertThat(compared.state()).isEqualTo(ProblemBaselineState.UNCHANGED);
            assertThat(compared.priorProblemId()).isEqualTo(priorProblemId);
            assertThat(compared.problem().anchor()).isEqualTo(anchor);
        });
    }

    private static Review closedReview(UUID id) {
        return Review.builder()
                .id(id)
                .status(ReviewStatus.COMPLETE)
                .versionKind(ReviewVersionKind.SUBMITTED_VERSION)
                .build();
    }

    private static PairResult pair(UUID result) {
        var pair = mock(PairResult.class);
        when(pair.getResultId()).thenReturn(result);
        return pair;
    }
}
