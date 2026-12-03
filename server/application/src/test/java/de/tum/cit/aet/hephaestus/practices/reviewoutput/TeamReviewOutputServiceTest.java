package de.tum.cit.aet.hephaestus.practices.reviewoutput;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.core.exception.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.integration.core.spi.TeamReader;
import de.tum.cit.aet.hephaestus.practices.model.Result;
import de.tum.cit.aet.hephaestus.practices.result.ResultRepository;
import de.tum.cit.aet.hephaestus.practices.review.ReviewContentStates;
import de.tum.cit.aet.hephaestus.practices.review.TeamReviewQueryService;
import de.tum.cit.aet.hephaestus.practices.review.TeamReviewQueryService.ReadableReview;
import de.tum.cit.aet.hephaestus.practices.review.model.Review;
import de.tum.cit.aet.hephaestus.practices.reviewoutput.TeamReviewOutputRepository.Change;
import de.tum.cit.aet.hephaestus.practices.reviewoutput.TeamReviewOutputRepository.PairResult;
import de.tum.cit.aet.hephaestus.practices.spi.Comparison;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewVersionKind;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;

class TeamReviewOutputServiceTest extends BaseUnitTest {
    private static final long WORKSPACE = 1L;
    private static final long ACCOUNT = 2L;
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

    @ParameterizedTest
    @CsvSource({"MEMBER, PRACTICE_FEEDBACK_DELIVERY", "STAFF, OPERATOR_EVIDENCE_REVIEW"})
    void shouldPassTheReadersPurposeWhenListingResults(TeamReader reader, SourceUsePurpose purpose) {
        int size = 25;
        admit(REVIEW, reader);
        var result = Result.builder().id(RESULT).build();
        var current = pair(RESULT);
        when(output.findFirst(WORKSPACE, REVIEW, size + 1)).thenReturn(List.of(current));
        when(results.findByWorkspaceIdAndIdIn(WORKSPACE, List.of(RESULT))).thenReturn(List.of(result));

        service.results(WORKSPACE, REVIEW, ACCOUNT, null, size);

        verify(presentation).memberResults(WORKSPACE, List.of(result), purpose);
    }

    @ParameterizedTest
    @CsvSource({"MEMBER, PRACTICE_FEEDBACK_DELIVERY", "STAFF, OPERATOR_EVIDENCE_REVIEW"})
    void shouldPassTheReadersPurposeWhenComparingProblems(TeamReader reader, SourceUsePurpose purpose) {
        admit(REVIEW, reader);
        admit(BASELINE, reader);
        var current = pair(RESULT);
        var previous = pair(PRIOR_RESULT);
        when(output.findBaseline(WORKSPACE, REVIEW)).thenReturn(Optional.of(BASELINE));
        when(output.findFirst(WORKSPACE, REVIEW, Integer.MAX_VALUE)).thenReturn(List.of(current));
        when(output.findFirst(WORKSPACE, BASELINE, Integer.MAX_VALUE)).thenReturn(List.of(previous));
        var prior = mock(Result.class);
        when(prior.getId()).thenReturn(PRIOR_RESULT);
        when(prior.isAdmissibleProof()).thenReturn(true);
        when(results.findPreviousComparable(WORKSPACE, RESULT)).thenReturn(Optional.of(prior));
        var problem = UUID.randomUUID();
        var change = mock(Change.class);
        when(change.getResultId()).thenReturn(RESULT);
        when(change.getPriorResultId()).thenReturn(PRIOR_RESULT);
        when(change.getProblemId()).thenReturn(problem);
        when(output.findChanges(WORKSPACE, Set.of(RESULT), Set.of(PRIOR_RESULT)))
                .thenReturn(List.of(change));

        assertThat(service.compare(WORKSPACE, REVIEW, BASELINE, ACCOUNT).comparison())
                .isEqualTo(Comparison.COMPARABLE);

        verify(presentation).memberProblems(WORKSPACE, Set.of(problem), purpose);
    }

    @Test
    void shouldAnswerAsUnknownWhenTheGuardFindsNoReader() {
        when(teamReviews.findReadable(WORKSPACE, REVIEW, ACCOUNT)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.results(WORKSPACE, REVIEW, ACCOUNT, null, 25))
                .isInstanceOf(EntityNotFoundException.class);
        assertThatThrownBy(() -> service.compare(WORKSPACE, REVIEW, BASELINE, ACCOUNT))
                .isInstanceOf(EntityNotFoundException.class);
        verifyNoInteractions(output, results, presentation, contentStates);
    }

    private void admit(UUID id, TeamReader reader) {
        var review = Review.builder()
                .id(id)
                .status(ReviewStatus.COMPLETE)
                .versionKind(ReviewVersionKind.SUBMITTED_VERSION)
                .build();
        when(teamReviews.findReadable(WORKSPACE, id, ACCOUNT))
                .thenReturn(Optional.of(new ReadableReview(review, reader)));
    }

    private static PairResult pair(UUID result) {
        var pair = mock(PairResult.class);
        when(pair.getResultId()).thenReturn(result);
        return pair;
    }
}
