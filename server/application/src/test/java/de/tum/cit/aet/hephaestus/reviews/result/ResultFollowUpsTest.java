package de.tum.cit.aet.hephaestus.reviews.result;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeQueries;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.problem.SightingRepository;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.spi.ProblemBaselineState;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.api.ItemRefDTO;
import de.tum.cit.aet.hephaestus.work.contract.Evidence;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.node.JsonNodeFactory;

class ResultFollowUpsTest extends BaseUnitTest {
    @Test
    void shouldReadEachRecordedVersionAndDropTheLinkWhenTheLaterResultLosesAccess() {
        var lineage = mock(SightingRepository.class);
        var results = mock(ResultFactsQuery.class);
        var visibility = mock(ResultVisibilityPolicy.class);
        var evidence = mock(Evidence.class);
        var query = new ResultFollowUps(lineage, results, visibility, evidence);
        var prior = result("old");
        var next = result("new");
        var problem = UUID.randomUUID();
        var laterProblem = UUID.randomUUID();
        var link = mock(SightingRepository.FollowUp.class);
        when(link.getResultId()).thenReturn(next.getId());
        when(link.getPriorProblemId()).thenReturn(problem);
        when(link.getProblemId()).thenReturn(laterProblem);
        when(link.getComparison()).thenReturn(ProblemBaselineState.UPDATED);
        when(link.getBaseVersion()).thenReturn("base-2");
        when(lineage.followUps(1, prior.getId(), 2, "work", 3, 4)).thenReturn(List.of(link));
        when(results.facts(1, List.of(next.getId()))).thenReturn(List.of(next.facts()));
        when(visibility.permitsShown(eq(1L), anyCollection(), eq(SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY)))
                .thenReturn(Set.of(next.getId()))
                .thenReturn(Set.of());
        when(evidence.reviewedHead("work", "old", "base-1")).thenReturn("head-1");
        when(evidence.reviewedHead("work", "new", "base-2")).thenReturn("head-2");
        var view = mock(ResultView.class);
        when(view.review())
                .thenReturn(Review.builder()
                        .itemId(2)
                        .itemKind("work")
                        .kind(ReviewKind.ITEM)
                        .itemVersion("old")
                        .baseVersion("base-1")
                        .build());
        when(view.version()).thenReturn(mock(ReviewPracticeQueries.PracticeVersionFacts.class));
        var origin = new ProviderReference.Origin("7", "QUILLROOM", "Quillroom", null);
        var source = new ProviderReference.Visible(
                "AVAILABLE",
                "11",
                "work",
                origin,
                new ProviderReference.Noun("work", "work"),
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null);
        when(view.item()).thenReturn(new ItemRefDTO("2", "work", null, null, source));
        var read = query.read(prior, view);
        assertThat(read.reviewedHead()).isEqualTo("head-1");
        assertThat(read.followUps()).singleElement().satisfies(pair -> {
            assertThat(pair.priorProblemId()).isEqualTo(problem);
            assertThat(pair.problemId()).isEqualTo(laterProblem);
            assertThat(pair.resultId()).isEqualTo(next.getId());
            assertThat(pair.reviewedHead()).isEqualTo("head-2");
            assertThat(pair.comparison()).isEqualTo(ProblemBaselineState.UPDATED);
        });
        assertThat(query.read(prior, view).followUps()).isEmpty();
        when(view.item()).thenReturn(new ItemRefDTO("2", "work", null, null, ProviderReference.UNAVAILABLE));
        assertThat(query.read(prior, view)).isEqualTo(ResultFollowUps.Read.EMPTY);
    }

    private static Result result(String version) {
        return Result.builder()
                .id(UUID.randomUUID())
                .reviewId(UUID.randomUUID())
                .workspaceId(1)
                .itemId(2)
                .itemKind("work")
                .revision(version)
                .practiceId(3)
                .practiceVersionId(5L)
                .developerId(4L)
                .outcome(ResultOutcome.NOT_MET)
                .summary("Problem")
                .explanation("Detail")
                .evidence(JsonNodeFactory.instance.objectNode())
                .recordedAt(Instant.EPOCH)
                .build();
    }
}
