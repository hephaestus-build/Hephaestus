package de.tum.cit.aet.hephaestus.reviews.practices.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonProcessingSuppression;
import de.tum.cit.aet.hephaestus.reviews.practices.review.dto.ReviewContentState;
import de.tum.cit.aet.hephaestus.reviews.practices.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewVersionKind;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.integration.core.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.integration.core.api.ItemRefDTO;
import de.tum.cit.aet.hephaestus.work.integration.core.api.TeamItemAttribution;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.SubmittedVersions;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.TeamItems;
import de.tum.cit.aet.hephaestus.workspaces.integration.core.spi.ContentAudienceGuard;
import de.tum.cit.aet.hephaestus.workspaces.practices.spi.ReviewAudience;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

class ReviewContentStatesTest extends BaseUnitTest {
    private static final long WORKSPACE = 1L;
    private static final UUID TEAM = UUID.randomUUID();
    private static final long READER = 7L;

    private final ItemIndexService items = mock(ItemIndexService.class);
    private final SubmittedVersions versions = mock(SubmittedVersions.class);
    private final ContentAudienceGuard audience = mock(ContentAudienceGuard.class);
    private final TeamItems teamItems = mock(TeamItems.class);
    private final PersonProcessingSuppression suppression = mock(PersonProcessingSuppression.class);
    private final ReviewContentStates states = new ReviewContentStates(
            items, versions, new TeamReaders(audience), new TeamItemAttribution(teamItems, suppression));

    @BeforeEach
    void signIn() {
        signInAs(Long.toString(READER));
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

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

        var page = List.of(first, again, endedReview, repository(ReviewAudience.OPERATIONAL));

        var hidden = states.forReader(WORKSPACE, page);
        assertThat(hidden.get(first.getId())).isEqualTo(ReviewContentState.HIDDEN);
        assertThat(hidden.get(again.getId())).isEqualTo(ReviewContentState.HIDDEN);
        assertThat(hidden.get(endedReview.getId())).isEqualTo(ReviewContentState.HIDDEN);
        verify(audience).readableTeams(WORKSPACE, READER);
        verify(items, never()).findAll(anyLong(), anyCollection());
        verify(versions, never()).states(anyLong(), anyCollection());
        verify(teamItems, never()).kindsOf(anyLong(), anyCollection());

        when(audience.readableTeams(WORKSPACE, READER)).thenReturn(Set.of(TEAM));
        when(teamItems.kindsOf(WORKSPACE, List.of(100L))).thenReturn(Map.of(100L, "team.board"));
        var read = states.forReader(WORKSPACE, page);
        assertThat(read.get(first.getId())).isEqualTo(ReviewContentState.SHOWN);
        assertThat(read.get(again.getId())).isEqualTo(ReviewContentState.SHOWN);
        assertThat(read.get(endedReview.getId())).isEqualTo(ReviewContentState.UNAVAILABLE);
        verify(audience, times(2)).readableTeams(WORKSPACE, READER);
        verify(items, times(1)).findAll(eq(WORKSPACE), anyCollection());
        @SuppressWarnings("unchecked") // Mockito's captor cannot name a generic type.
        ArgumentCaptor<Collection<SubmittedVersions.Ref>> asked = ArgumentCaptor.forClass(Collection.class);
        verify(versions, times(1)).states(eq(WORKSPACE), asked.capture());
        assertThat(asked.getValue()).hasSize(2);
        verify(teamItems).kindsOf(WORKSPACE, List.of(100L));
    }

    @Test
    void shouldNotAskThePortForAReviewOfARepositoryOrAnItem() {
        var operational = repository(ReviewAudience.OPERATIONAL);
        var team = repository(ReviewAudience.TEAM);

        var read = states.forReader(WORKSPACE, List.of(operational, team));

        assertThat(read.get(operational.getId())).isEqualTo(ReviewContentState.SHOWN);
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

    /** Current team members read its reviews through the guard. Other readers see review metadata. */
    @Test
    void shouldShowATeamReviewOnlyToAReaderWhomTheGuardLetsReadItsTeam() {
        var team = repository(ReviewAudience.TEAM);
        var operational = repository(ReviewAudience.OPERATIONAL);
        when(audience.readableTeams(WORKSPACE, READER)).thenReturn(Set.of(TEAM));

        assertThat(states.forReader(WORKSPACE, List.of(team, operational)))
                .containsEntry(team.getId(), ReviewContentState.SHOWN)
                .containsEntry(operational.getId(), ReviewContentState.SHOWN);
        assertThat(states.shows(WORKSPACE, team)).isTrue();

        when(audience.readableTeams(WORKSPACE, READER)).thenReturn(Set.of());
        assertThat(states.shows(WORKSPACE, team)).isFalse();
        assertThat(states.shows(WORKSPACE, operational)).isTrue();
    }

    @Test
    void shouldShowNoTeamContentToARequestWithoutASignedInAccount() {
        SecurityContextHolder.clearContext();
        var team = repository(ReviewAudience.TEAM);

        assertThat(states.forReader(WORKSPACE, List.of(team))).containsEntry(team.getId(), ReviewContentState.HIDDEN);
        verify(audience, never()).readableTeams(anyLong(), anyLong());
    }

    private static void signInAs(String subject) {
        var token = Jwt.withTokenValue("t")
                .header("alg", "ES256")
                .subject(subject)
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(60))
                .build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(token));
    }

    /** R4: hidden work keeps that it was removed, as a UTC day (ADR 0125 decision 14); unavailable work, exactly. */
    @Test
    void shouldGiveHiddenWorkTheUtcDayOnWhichItWasRemoved() {
        var removed = Instant.parse("2026-11-20T23:59:59.999Z");
        var item = new ItemRefDTO("9", "team.board", null, null, "A board", null, null, null, null, removed);

        assertThat(ReviewContentStates.withheld(item, true).removedAt())
                .isEqualTo(Instant.parse("2026-11-20T00:00:00Z"));
        assertThat(ReviewContentStates.withheld(item, false).removedAt()).isEqualTo(removed);
        assertThat(ReviewContentStates.withheld(
                                new ItemRefDTO("9", "team.board", null, null, "A board", null, null, null, null, null),
                                true)
                        .removedAt())
                .isNull();
        assertThat(ReviewContentStates.day(Instant.parse("2026-11-21T00:00:00Z")))
                .isEqualTo(Instant.parse("2026-11-21T00:00:00Z"));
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

    private static Review repository(ReviewAudience audience) {
        return Review.builder()
                .id(UUID.randomUUID())
                .workspaceId(WORKSPACE)
                .itemId(20L)
                .kind(ReviewKind.SCAN)
                .itemVersion("4f9c2e1b7a3d5e6f8091a2b3c4d5e6f708192a3b")
                .versionKind(ReviewVersionKind.REPOSITORY_COMMIT)
                .audience(audience)
                .audienceTeamId(audience == ReviewAudience.TEAM ? TEAM : null)
                .build();
    }
}
