package de.tum.cit.aet.hephaestus.practices.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.integration.core.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.integration.core.spi.ItemKind;
import de.tum.cit.aet.hephaestus.integration.core.spi.ItemRef;
import de.tum.cit.aet.hephaestus.integration.core.spi.SubmittedVersions;
import de.tum.cit.aet.hephaestus.practices.review.dto.ReviewContentState;
import de.tum.cit.aet.hephaestus.practices.review.model.Review;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewVersionKind;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class ReviewContentStatesTest extends BaseUnitTest {
    private static final long WORKSPACE = 1L;
    private static final UUID TEAM = UUID.randomUUID();

    private final ItemIndexService items = mock(ItemIndexService.class);
    private final SubmittedVersions versions = mock(SubmittedVersions.class);
    private final ReviewContentStates states = new ReviewContentStates(items, versions);

    @Test
    void shouldAskThePortOncePerPageForEachDistinctVersion() {
        UUID available = UUID.randomUUID();
        UUID ended = UUID.randomUUID();
        when(items.findAll(eq(WORKSPACE), anyCollection()))
                .thenReturn(Map.of(10L, teamItem(10L, 100L), 11L, teamItem(11L, 101L)));
        when(versions.states(eq(WORKSPACE), anyCollection()))
                .thenReturn(Map.of(
                        new SubmittedVersions.Ref(100L, available), SubmittedVersions.State.AVAILABLE,
                        new SubmittedVersions.Ref(101L, ended), SubmittedVersions.State.ENDED));
        var first = submitted(10L, available.toString());
        var again = submitted(10L, available.toString());
        var endedReview = submitted(11L, ended.toString());

        var read = states.onTodaysRoutes(WORKSPACE, List.of(first, again, endedReview, repository(null)));

        assertThat(read.get(first.getId())).isEqualTo(ReviewContentState.HIDDEN);
        assertThat(read.get(again.getId())).isEqualTo(ReviewContentState.HIDDEN);
        assertThat(read.get(endedReview.getId())).isEqualTo(ReviewContentState.UNAVAILABLE);
        verify(items, times(1)).findAll(eq(WORKSPACE), anyCollection());
        @SuppressWarnings("unchecked") // Mockito's captor cannot name a generic type.
        ArgumentCaptor<Collection<SubmittedVersions.Ref>> asked = ArgumentCaptor.forClass(Collection.class);
        verify(versions, times(1)).states(eq(WORKSPACE), asked.capture());
        assertThat(asked.getValue()).hasSize(2);
    }

    @Test
    void shouldNotAskThePortForAReviewOfARepositoryOrAnItem() {
        var operational = repository(ReviewAudience.OPERATIONAL);
        var older = repository(null);
        var team = repository(ReviewAudience.TEAM);

        var read = states.onTodaysRoutes(WORKSPACE, List.of(operational, older, team));

        assertThat(read.get(operational.getId())).isEqualTo(ReviewContentState.SHOWN);
        assertThat(read.get(older.getId())).isEqualTo(ReviewContentState.SHOWN);
        assertThat(read.get(team.getId())).isEqualTo(ReviewContentState.HIDDEN);
        verify(items, never()).findAll(anyLong(), anyCollection());
        verify(versions, never()).states(anyLong(), anyCollection());
    }

    @Test
    void shouldReadAReviewThatNamesNoKnownVersionAsUnavailable() {
        UUID unknown = UUID.randomUUID();
        when(items.findAll(eq(WORKSPACE), anyCollection()))
                .thenReturn(Map.of(
                        10L,
                        teamItem(10L, 100L),
                        12L,
                        new ItemRef(WORKSPACE, 12L, new ItemKind("scm.pull_request"), 7L, 4L, null)));
        when(versions.states(eq(WORKSPACE), anyCollection()))
                .thenReturn(Map.of(new SubmittedVersions.Ref(100L, unknown), SubmittedVersions.State.UNKNOWN));
        var notAVersion = submitted(10L, "version-1");
        var noSuchVersion = submitted(10L, unknown.toString());
        var gone = submitted(99L, UUID.randomUUID().toString());
        var notTeamWork = submitted(12L, UUID.randomUUID().toString());

        assertThat(states.unavailable(WORKSPACE, List.of(notAVersion, noSuchVersion, gone, notTeamWork)))
                .containsExactlyInAnyOrder(
                        notAVersion.getId(), noSuchVersion.getId(), gone.getId(), notTeamWork.getId());
    }

    private static ItemRef teamItem(long itemId, long teamItemId) {
        return new ItemRef(WORKSPACE, itemId, new ItemKind("team.board"), teamItemId, null, null);
    }

    private static Review submitted(long itemId, String version) {
        return Review.builder()
                .id(UUID.randomUUID())
                .workspaceId(WORKSPACE)
                .itemId(itemId)
                .kind(ReviewKind.ITEM)
                .itemVersion(version)
                .versionKind(ReviewVersionKind.SUBMITTED_VERSION)
                .audience(ReviewAudience.TEAM)
                .audienceTeamId(TEAM)
                .build();
    }

    private static Review repository(@Nullable ReviewAudience audience) {
        return Review.builder()
                .id(UUID.randomUUID())
                .workspaceId(WORKSPACE)
                .itemId(20L)
                .kind(ReviewKind.SCAN)
                .itemVersion("4f9c2e1b7a3d5e6f8091a2b3c4d5e6f708192a3b")
                .versionKind(audience == null ? null : ReviewVersionKind.REPOSITORY_COMMIT)
                .audience(audience)
                .audienceTeamId(audience == ReviewAudience.TEAM ? TEAM : null)
                .build();
    }
}
