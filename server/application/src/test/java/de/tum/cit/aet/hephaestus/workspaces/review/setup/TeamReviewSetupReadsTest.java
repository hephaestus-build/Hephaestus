package de.tum.cit.aet.hephaestus.workspaces.review.setup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.review.setup.ReviewSetupRepository.StandingPractice;
import de.tum.cit.aet.hephaestus.workspaces.spi.TeamReviewSetupPractices;
import de.tum.cit.aet.hephaestus.workspaces.spi.TeamReviewSetups.Offered;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.InjectMocks;
import org.mockito.Mock;

class TeamReviewSetupReadsTest extends BaseUnitTest {
    private static final long WORKSPACE = 1L;

    @Mock
    private ReviewSetupRepository setups;

    @Mock
    private TeamReviewSetupPractices practices;

    @InjectMocks
    private TeamReviewSetupReads reads;

    @Test
    void shouldListThePracticesInUseBySlugAndLeaveOutASetupWithoutOne() {
        var cups = UUID.randomUUID();
        var mugs = UUID.randomUUID();
        var cupsSetup = UUID.randomUUID();
        var teams = List.of(cups, mugs);
        // Practice 2 has the first slug, and practice 3 is not in use.
        when(setups.findStandingPracticesOfTeams(WORKSPACE, teams))
                .thenReturn(List.of(
                        new StandingPractice(cups, cupsSetup, 1),
                        new StandingPractice(cups, cupsSetup, 2),
                        new StandingPractice(cups, cupsSetup, 3),
                        new StandingPractice(mugs, UUID.randomUUID(), 3)));
        var slugs = new LinkedHashMap<Long, String>();
        slugs.put(2L, "board-a");
        slugs.put(1L, "board-b");
        when(practices.slugsInUse(WORKSPACE, Set.of(1L, 2L, 3L))).thenReturn(slugs);

        assertThat(reads.standingOf(WORKSPACE, teams))
                .isEqualTo(Map.of(cups, new Offered(cupsSetup, List.of("board-a", "board-b"))));
    }

    @Test
    void shouldKeepTheNewestSetupWithAPracticeInUseWhenATeamHasTwo() {
        var team = UUID.randomUUID();
        var older = UUID.randomUUID();
        var newer = UUID.randomUUID();
        when(setups.findStandingPracticesOfTeams(WORKSPACE, List.of(team)))
                .thenReturn(List.of(new StandingPractice(team, older, 1), new StandingPractice(team, newer, 2)));
        when(practices.slugsInUse(WORKSPACE, Set.of(1L, 2L)))
                .thenReturn(Map.of(1L, "board-a", 2L, "board-b"))
                .thenReturn(Map.of(1L, "board-a"));

        assertThat(reads.standingOf(WORKSPACE, List.of(team)))
                .isEqualTo(Map.of(team, new Offered(newer, List.of("board-b"))));
        assertThat(reads.standingOf(WORKSPACE, List.of(team)))
                .as("a setup whose practices are not in use hides no other")
                .isEqualTo(Map.of(team, new Offered(older, List.of("board-a"))));
    }
}
