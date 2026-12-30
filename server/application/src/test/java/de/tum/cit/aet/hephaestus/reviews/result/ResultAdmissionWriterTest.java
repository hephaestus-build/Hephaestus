package de.tum.cit.aet.hephaestus.reviews.result;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.spi.HistoryCustody;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackModeQuery;
import de.tum.cit.aet.hephaestus.reviews.review.PracticeReviewCoverageService;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewInvocationFence;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewItemCustody;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewPracticeRepository;
import de.tum.cit.aet.hephaestus.reviews.review.WorkspaceReviewScope;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.review.model.ReviewItem;
import de.tum.cit.aet.hephaestus.reviews.spi.About;
import de.tum.cit.aet.hephaestus.reviews.spi.CapturedTextProbe;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultCandidate;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultEvidence;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewItemState;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewWithholdings;
import de.tum.cit.aet.hephaestus.reviews.spi.WithheldItem;
import de.tum.cit.aet.hephaestus.reviews.spi.WorkflowFacts;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Clock;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class ResultAdmissionWriterTest extends BaseUnitTest {
    @Test
    void withholdsTheWholePracticeWhenItsSecondAuthorIsNoLongerEligible() {
        var job = UUID.randomUUID();
        var review = Review.builder().id(UUID.randomUUID()).workspaceId(1L).build();
        var member = ReviewItem.builder().jobId(job).practiceId(31).itemId(2).build();
        var first = candidate(5L);
        var second = candidate(7L);
        var fence = mock(ReviewInvocationFence.class);
        when(fence.lock(1, review.getId(), job, 0)).thenReturn(review);
        var assignments = mock(CandidateAssignments.class);
        when(assignments.lock(1, review, job, first)).thenReturn(member);
        when(assignments.lock(1, review, job, second)).thenReturn(member);
        var policy = mock(ResultAdmissionPolicy.class);
        when(policy.assess(1, review, job))
                .thenReturn(new ResultAdmissionPolicy.Assessment(
                        false,
                        new HistoryCustody(true, false, List.of(), List.of(), List.of(job)),
                        false,
                        null,
                        new PracticeReviewCoverageService.Admission(Set.of(5L), WorkspaceReviewScope.ALL)));
        var writer = new ResultAdmissionWriter(
                fence,
                mock(ReviewPracticeRepository.class),
                assignments,
                policy,
                mock(ResultAdmission.class),
                mock(FeedbackModeQuery.class),
                mock(ResultRepository.class),
                mock(ResultProofMapper.class),
                new JsonMapper(),
                mock(ReviewItemCustody.class),
                Clock.systemUTC());

        var receipt = writer.admitLocked(1, review.getId(), job, 0, List.of(first, second), CapturedTextProbe.NONE);

        assertThat(receipt.resultIds()).isEmpty();
        assertThat(receipt.withheldItems())
                .containsExactly(new WithheldItem(31, 2, ReviewWithholdings.ROLE_UNAVAILABLE));
        assertThat(member.getState()).isEqualTo(ReviewItemState.WITHHELD);
        assertThat(review.getAdmittedAt()).isNull();
    }

    private static ResultCandidate candidate(long person) {
        return new ResultCandidate(
                31,
                32,
                2,
                "docs:one",
                About.account(person, "AUTHOR"),
                ResultOutcome.MET,
                "Clear names",
                "The names state their purpose.",
                new ResultEvidence(List.of(), null, null, List.of()),
                null,
                WorkflowFacts.empty(),
                List.of());
    }
}
