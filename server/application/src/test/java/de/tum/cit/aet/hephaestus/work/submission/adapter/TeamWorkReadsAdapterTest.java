package de.tum.cit.aet.hephaestus.work.submission.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.TeamReviewObservations;
import de.tum.cit.aet.hephaestus.work.spi.TeamSubmissions;
import de.tum.cit.aet.hephaestus.work.spi.TeamSubmissions.Sender;
import de.tum.cit.aet.hephaestus.workspaces.project.spi.TeamWorkReads.LatestReview;
import de.tum.cit.aet.hephaestus.workspaces.project.spi.TeamWorkReads.TeamItem;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class TeamWorkReadsAdapterTest extends BaseUnitTest {
    private final TeamSubmissions submissions = mock(TeamSubmissions.class);
    private final TeamReviewObservations reviews = mock(TeamReviewObservations.class);
    private final TeamWorkReadsAdapter adapter = new TeamWorkReadsAdapter(submissions, reviews);
    private final UUID teamId = UUID.randomUUID();

    // The host reads the same answer a submission gets, for the same sender.
    @Test
    void shouldAdmitTheSenderThatASubmissionAdmits() {
        when(submissions.admits(new Sender(2L, teamId, 1L))).thenReturn(true);

        assertThat(adapter.admits(2L, teamId, 1L)).isTrue();
        assertThat(adapter.admits(2L, teamId, 3L)).isFalse();
    }

    @Test
    void shouldReturnEachItemAndLatestReviewWithItsValues() {
        UUID version = UUID.randomUUID();
        UUID review = UUID.randomUUID();
        Instant submitted = Instant.parse("2026-12-18T10:00:00Z");
        Instant requested = Instant.parse("2026-12-18T11:00:00Z");
        when(submissions.items(new Sender(2L, teamId, 1L)))
                .thenReturn(List.of(
                        new TeamSubmissions.Item(7L, new ItemKind("team.board"), "Cups", version, 3, submitted)));
        when(reviews.latest(2L, teamId, 1L, List.of(7L)))
                .thenReturn(
                        Map.of(7L, new TeamReviewObservations.Latest(review, version, 3, "COMPLETE", true, requested)));

        assertThat(adapter.items(2L, teamId, 1L))
                .containsExactly(new TeamItem(7L, "team.board", "Cups", version, 3, submitted));
        assertThat(adapter.latestReviews(2L, teamId, 1L, List.of(7L)))
                .containsExactlyEntriesOf(
                        Map.of(7L, new LatestReview(review, version, 3, "COMPLETE", true, requested)));
    }

    @Test
    void shouldReturnOnlyTheItemsThatTheSubmissionsFindForTheSourceKey() {
        UUID source = UUID.randomUUID();
        UUID version = UUID.randomUUID();
        Instant submitted = Instant.parse("2026-12-18T10:00:00Z");
        when(submissions.itemsWithSource(new Sender(2L, teamId, 1L), source))
                .thenReturn(List.of(
                        new TeamSubmissions.Item(7L, new ItemKind("team.board"), "Cups", version, 3, submitted)));

        assertThat(adapter.itemsWithSource(2L, teamId, 1L, source))
                .containsExactly(new TeamItem(7L, "team.board", "Cups", version, 3, submitted));
        assertThat(adapter.itemsWithSource(2L, teamId, 1L, UUID.randomUUID())).isEmpty();
    }
}
