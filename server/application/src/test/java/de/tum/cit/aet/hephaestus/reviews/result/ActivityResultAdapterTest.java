package de.tum.cit.aet.hephaestus.reviews.result;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.reviews.model.ResultFacts;
import de.tum.cit.aet.hephaestus.reviews.spi.CurrentDeveloperLookup;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.workspaces.spi.StandingWorkspaceAccess;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ActivityResultAdapterTest extends BaseUnitTest {
    private final CurrentDeveloperLookup developer = mock(CurrentDeveloperLookup.class);
    private final StandingWorkspaceAccess access = mock(StandingWorkspaceAccess.class);
    private final ResultRepository results = mock(ResultRepository.class);
    private final ResultFactsQuery facts = mock(ResultFactsQuery.class);
    private final ResultVisibilityPolicy visibility = mock(ResultVisibilityPolicy.class);
    private final ActivityResultAdapter query =
            new ActivityResultAdapter(developer, access, results, facts, visibility);

    @Test
    void shouldReadNothingForAnotherReaderOrAfterMembershipEnds() {
        when(developer.currentDeveloperId()).thenReturn(Optional.of(2L));
        assertThat(query.forReader(1, 3, List.of(5L))).isEmpty();
        verifyNoInteractions(access);
        assertThat(query.forReader(1, 2, List.of(5L))).isEmpty();
        verifyNoInteractions(results, facts, visibility);
    }

    @Test
    void shouldOmitTheWholeReviewWhenOneResultIsWithheld() {
        var review = UUID.randomUUID();
        var later = result(review, 5, 2, ResultOutcome.MET);
        var earlier = result(review, 5, 1, ResultOutcome.NOT_MET);
        var other = result(UUID.randomUUID(), 6, 3, ResultOutcome.MET);
        var items = List.of(5L, 6L);
        var rows = List.of(later, other, earlier);
        var ids = rows.stream().map(ResultFacts::id).toList();
        when(developer.currentDeveloperId()).thenReturn(Optional.of(2L));
        when(access.isMember(1, 2)).thenReturn(true);
        when(results.latestOwnActivityResults(1, 2, items)).thenReturn(ids);
        when(facts.facts(1, ids)).thenReturn(rows);
        when(visibility.permitsShown(1, rows, SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY))
                .thenReturn(Set.copyOf(ids))
                .thenReturn(Set.of(other.id(), earlier.id()));
        var shown = query.forReader(1, 2, items);
        assertThat(shown).containsOnlyKeys(5L, 6L);
        assertThat(shown.get(5L)).satisfies(outcome -> {
            assertThat(outcome.reviewId()).isEqualTo(review);
            assertThat(outcome.recordedAt()).isEqualTo(later.recordedAt());
            assertThat(outcome.resultIds()).containsExactly(earlier.id(), later.id());
            assertThat(outcome.counts()).containsEntry("NOT_MET", 1).containsEntry("MET", 1);
        });
        assertThat(query.forReader(1, 2, items)).containsOnlyKeys(6L);
    }

    private static ResultFacts result(UUID review, long item, long second, ResultOutcome outcome) {
        return new ResultFacts(
                UUID.randomUUID(),
                1,
                review,
                second,
                9L,
                item,
                "version",
                2L,
                outcome,
                null,
                "Result",
                false,
                Instant.ofEpochSecond(second),
                null,
                null,
                true,
                true,
                List.of("source"));
    }
}
