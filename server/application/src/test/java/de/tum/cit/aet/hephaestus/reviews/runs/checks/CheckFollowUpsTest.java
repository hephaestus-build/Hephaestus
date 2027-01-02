package de.tum.cit.aet.hephaestus.reviews.runs.checks;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.context.entities.items.contract.Evidence;
import de.tum.cit.aet.hephaestus.context.queries.ItemRefDTO;
import de.tum.cit.aet.hephaestus.learning.spi.ReviewPracticeQueries;
import de.tum.cit.aet.hephaestus.reviews.checks.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ProblemBaselineState;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.Severity;
import de.tum.cit.aet.hephaestus.reviews.findings.FindingRepository;
import de.tum.cit.aet.hephaestus.reviews.findings.model.Finding;
import de.tum.cit.aet.hephaestus.reviews.runs.model.Review;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CheckFollowUpsTest extends BaseUnitTest {
    @Test
    void shouldReadEachRecordedVersionAndDropTheLinkWhenTheLaterResultLosesAccess() {
        var findings = mock(FindingRepository.class);
        var checks = mock(CheckFactsQuery.class);
        var visibility = mock(CheckVisibilityPolicy.class);
        var evidence = mock(Evidence.class);
        var query = new CheckFollowUps(findings, checks, visibility, evidence);
        var prior = check("old");
        var next = check("new");
        var problem = UUID.randomUUID();
        var link = mock(FindingRepository.FollowUp.class);
        when(link.getCheckId()).thenReturn(next.getId());
        when(link.getProblemId()).thenReturn(problem);
        when(link.getSeen()).thenReturn(true);
        when(link.getBaseVersion()).thenReturn("base-2");
        when(findings.findFollowUps(1, prior.getId())).thenReturn(List.of(link));
        when(findings.findSeen(1, List.of(prior.getId(), next.getId())))
                .thenReturn(List.of(
                        finding(prior, problem, "One caller fails"), finding(next, problem, "Two callers fail")));
        when(checks.facts(1, List.of(next.getId()))).thenReturn(List.of(next.facts()));
        when(visibility.permitsShown(eq(1L), anyCollection(), eq(SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY)))
                .thenReturn(Set.of(next.getId()))
                .thenReturn(Set.of());
        when(evidence.reviewedHead("work", "old", "base-1")).thenReturn("head-1");
        when(evidence.reviewedHead("work", "new", "base-2")).thenReturn("head-2");
        var view = mock(CheckView.class);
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
            assertThat(pair.problemId()).isEqualTo(problem);
            assertThat(pair.checkId()).isEqualTo(next.getId());
            assertThat(pair.reviewedHead()).isEqualTo("head-2");
            assertThat(pair.comparison()).isEqualTo(ProblemBaselineState.UPDATED);
        });
        assertThat(query.read(prior, view).followUps()).isEmpty();
        when(view.item()).thenReturn(new ItemRefDTO("2", "work", null, null, ProviderReference.UNAVAILABLE));
        assertThat(query.read(prior, view)).isEqualTo(CheckFollowUps.Read.EMPTY);
    }

    private static ReviewCheck check(String version) {
        return ReviewCheck.builder()
                .id(UUID.randomUUID())
                .reviewId(UUID.randomUUID())
                .workspaceId(1)
                .itemId(2)
                .itemKind("work")
                .revision(version)
                .practiceId(3)
                .practiceVersionId(5L)
                .aboutAccountId(4L)
                .aboutRole("AUTHOR")
                .outcome(CheckOutcome.NOT_MET)
                .summary("Problem")
                .explanation("Detail")
                .recordedAt(Instant.EPOCH)
                .build();
    }

    private static Finding finding(ReviewCheck check, UUID problem, String explanation) {
        return Finding.builder()
                .workspaceId(1)
                .checkId(check.getId())
                .problemId(problem)
                .position(0)
                .severity(Severity.MAJOR)
                .statement("A recorded problem")
                .explanation(explanation)
                .build();
    }
}
