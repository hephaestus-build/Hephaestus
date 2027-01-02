package de.tum.cit.aet.hephaestus.reviews.runs.checks;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.signin.spi.WorkspaceAdminAssurance;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkCheckDTO;
import de.tum.cit.aet.hephaestus.learning.spi.ReviewPracticeQueries;
import de.tum.cit.aet.hephaestus.learning.spi.ReviewPracticeQueries.PracticeVersionFacts;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.WorkspaceAccessService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.StandingWorkspaceAccess;
import de.tum.cit.aet.hephaestus.reviews.checks.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CurrentDeveloperLookup;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewPersonDTO;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.runs.ProductReferenceQuery;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.runs.WorkReadAccess;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.OpenEvidence.Snapshot;
import de.tum.cit.aet.hephaestus.reviews.runs.model.Review;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.node.JsonNodeFactory;

class ActivityCheckAdapterTest extends BaseUnitTest {
    private final CurrentDeveloperLookup developer = mock(CurrentDeveloperLookup.class);
    private final StandingWorkspaceAccess access = mock(StandingWorkspaceAccess.class);
    private final CheckRepository checks = mock(CheckRepository.class);
    private final CheckReaders readers = mock(CheckReaders.class);
    private final ReviewPracticeQueries practices = mock(ReviewPracticeQueries.class);
    private final CheckVisibilityPolicy visibility = mock(CheckVisibilityPolicy.class);
    private final WorkspaceAccessService roles = mock(WorkspaceAccessService.class);
    private final WorkspaceAdminAssurance assurance = mock(WorkspaceAdminAssurance.class);
    private final ReviewRepository reviews = mock(ReviewRepository.class);
    private final WorkReadAccess history = mock(WorkReadAccess.class);
    private final ProductReferenceQuery references = mock(ProductReferenceQuery.class);
    private final ActivityCheckAdapter query = new ActivityCheckAdapter(
            developer,
            access,
            checks,
            readers,
            new Snapshot(),
            practices,
            visibility,
            roles,
            assurance,
            reviews,
            history,
            references);

    @Test
    void shouldReadNothingForAnotherReaderOrAfterMembershipEnds() {
        when(developer.currentDeveloperId()).thenReturn(Optional.of(2L));
        assertThat(query.forReader(1, 3, List.of(5L))).isEmpty();
        assertThat(query.forItem(1, 3, 5)).isEmpty();
        verifyNoInteractions(access);
        assertThat(query.forReader(1, 2, List.of(5L))).isEmpty();
        verifyNoInteractions(checks, readers, practices, visibility);
    }

    @Test
    void shouldOmitTheWholeReviewWhenOneResultIsWithheld() {
        var review = UUID.randomUUID();
        var later = check(review, 5, 2, CheckOutcome.MET);
        var earlier = check(review, 5, 1, CheckOutcome.NOT_MET, null);
        var other = check(UUID.randomUUID(), 6, 3, CheckOutcome.MET);
        var items = List.of(5L, 6L);
        var rows = List.of(earlier, later, other);
        var ids = rows.stream().map(ReviewCheck::getId).toList();
        when(developer.currentDeveloperId()).thenReturn(Optional.of(2L));
        when(access.isMember(1, 2)).thenReturn(true);
        when(readers.onItems(1, 2, Set.copyOf(items)))
                .thenReturn(new TreeMap<>(Map.of(5L, List.of(earlier, later), 6L, List.of(other))));
        when(visibility.permitsShown(1, CheckTestFixtures.facts(rows), SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY))
                .thenReturn(Set.copyOf(ids))
                .thenReturn(Set.of(other.getId(), earlier.getId()));
        var shown = query.forReader(1, 2, items);
        assertThat(shown).containsOnlyKeys(5L, 6L);
        assertThat(shown.get(5L)).satisfies(outcome -> {
            assertThat(outcome.reviewId()).isEqualTo(review);
            assertThat(outcome.recordedAt()).isEqualTo(later.getRecordedAt());
            assertThat(outcome.checkIds()).containsExactly(earlier.getId(), later.getId());
            assertThat(outcome.aboutYou()).containsExactly(later.getId());
            assertThat(outcome.counts()).containsEntry("NOT_MET", 1).containsEntry("MET", 1);
        });
        assertThat(query.forReader(1, 2, items)).containsOnlyKeys(6L);
    }

    @Test
    void shouldWithholdTheOutcomeAndItsExplanationsTogetherWhenAccessChanges() {
        var review = UUID.randomUUID();
        var first = check(review, 5, 1, CheckOutcome.MET);
        var second = check(review, 5, 2, CheckOutcome.NOT_MET);
        var rows = List.of(first, second);
        var ids = List.of(first.getId(), second.getId());
        when(developer.currentDeveloperId()).thenReturn(Optional.of(2L));
        when(access.isMember(1, 2)).thenReturn(true);
        when(readers.onItems(1, 2, Set.of(5L))).thenReturn(Map.of(5L, rows));
        when(visibility.permitsShown(1, CheckTestFixtures.facts(rows), SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY))
                .thenReturn(Set.copyOf(ids))
                .thenReturn(Set.of(first.getId()));
        when(practices.versions(1, Set.of(11L, 12L)))
                .thenReturn(Map.of(11L, pin(1, "Route tests"), 12L, pin(2, "Reload")));
        var detail = query.forItem(1, 2, 5).orElseThrow();
        assertThat(detail.outcome().checkIds()).containsExactly(first.getId(), second.getId());
        assertThat(detail.checks())
                .containsExactly(
                        new WorkCheckDTO(first.getId(), "Route tests", "MET", "Reason 1"),
                        new WorkCheckDTO(second.getId(), "Reload", "NOT_MET", "Reason 2"));
        assertThat(query.forItem(1, 2, 5)).isEmpty();
    }

    @Test
    void shouldRequireTheCurrentAdminGrantAndTheSameReviewAndEvidenceAsReviews() {
        var id = UUID.randomUUID();
        var row = check(id, 5, 1, CheckOutcome.NOT_MET);
        var review = Review.builder()
                .workspaceId(1)
                .id(id)
                .itemId(5)
                .kind(ReviewKind.ITEM)
                .status(ReviewStatus.COMPLETE)
                .audience(ReviewAudience.OPERATIONAL)
                .build();
        var items = List.of(5L);
        var rows = List.of(row);
        when(developer.currentDeveloperId()).thenReturn(Optional.of(3L));
        when(access.isMember(1, 3)).thenReturn(true);
        when(roles.isAdminWithoutElevation()).thenReturn(true);
        when(access.mayAdminister(1, 3)).thenReturn(true);
        when(checks.latestStaffActivityChecks(1, 3, items)).thenReturn(rows);
        when(visibility.permitsShown(1, CheckTestFixtures.facts(rows), SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW))
                .thenReturn(Set.of(row.getId()));
        when(reviews.findByWorkspaceIdAndIdIn(1, Set.of(id))).thenReturn(List.of(review));
        when(history.permitsInHistory(review, 3)).thenReturn(true);
        when(references.developers(1, Set.of(2L)))
                .thenReturn(Map.of(2L, new ReviewPersonDTO("2", "Sam Rivera", null, List.of())));
        var detail = query.forItem(1, 3, 5).orElseThrow();
        assertThat(detail.outcome().reviewId()).isEqualTo(id);
        assertThat(detail.outcome().checkIds()).isEmpty();
        assertThat(detail.checks()).isEmpty();
        assertThat(query.forReader(1, 3, items)).containsEntry(5L, detail.outcome());
        when(history.permitsInHistory(review, 3)).thenReturn(false);
        assertThat(query.forItem(1, 3, 5)).isEmpty();
        when(history.permitsInHistory(review, 3)).thenReturn(true);
        when(visibility.permitsShown(1, CheckTestFixtures.facts(rows), SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW))
                .thenReturn(Set.of());
        assertThat(query.forReader(1, 3, items)).isEmpty();
        when(visibility.permitsShown(1, CheckTestFixtures.facts(rows), SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW))
                .thenReturn(Set.of(row.getId()));
        when(access.mayAdminister(1, 3)).thenReturn(false);
        assertThat(query.forItem(1, 3, 5)).isEmpty();
        assertThat(query.forReader(1, 3, items)).isEmpty();
    }

    private static PracticeVersionFacts pin(long practice, String name) {
        return new PracticeVersionFacts(
                1,
                practice + 10,
                practice,
                "practice-" + practice,
                1,
                name,
                "digest",
                1,
                JsonNodeFactory.instance.objectNode());
    }

    private static ReviewCheck check(UUID review, long item, long second, CheckOutcome outcome) {
        return check(review, item, second, outcome, 2L);
    }

    private static ReviewCheck check(UUID review, long item, long second, CheckOutcome outcome, @Nullable Long about) {
        return ReviewCheck.builder()
                .id(UUID.randomUUID())
                .workspaceId(1)
                .reviewId(review)
                .practiceId(second)
                .practiceVersionId(second + 10)
                .itemId(item)
                .revision("version")
                .aboutAccountId(about)
                .aboutRole(about == null ? null : "AUTHOR")
                .outcome(outcome)
                .summary("ReviewCheck")
                .explanation("Reason " + second)
                .recordedSourceKinds(new String[] {"source"})
                .recordedAt(Instant.ofEpochSecond(second))
                .build();
    }
}
