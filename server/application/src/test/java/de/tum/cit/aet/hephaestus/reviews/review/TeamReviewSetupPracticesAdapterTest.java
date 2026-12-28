package de.tum.cit.aet.hephaestus.reviews.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.practices.contract.PracticeFeedbackMode;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeLocks;
import de.tum.cit.aet.hephaestus.practices.contract.Practices;
import de.tum.cit.aet.hephaestus.practices.contract.PresentPractice;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeQueries;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeQueries.PracticeFacts;
import de.tum.cit.aet.hephaestus.practices.version.PracticeContractFixtures;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.work.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.workspaces.spi.TeamReviewSetupPractices.HeldPractice;
import de.tum.cit.aet.hephaestus.workspaces.spi.TeamReviewSetupPractices.Verdict;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.mockito.InjectMocks;
import org.mockito.Mock;

class TeamReviewSetupPracticesAdapterTest extends BaseUnitTest {

    private static final long WORKSPACE = 1L;

    @Mock
    private ReviewPracticeQueries practices;

    @Mock
    private Practices present;

    @Mock
    private PracticeLocks locks;

    @Mock
    private ItemDescriptorRegistry descriptors;

    @Mock
    private ReviewGate gate;

    @InjectMocks
    private TeamReviewSetupPracticesAdapter adapter;

    @Test
    void shouldReturnOnlyPracticesInUseWhenSlugsNameOthers() {
        when(practices.idsInUse(WORKSPACE, Set.of("naming", "drafted"))).thenReturn(Map.of("naming", 2L));

        assertThat(adapter.inUse(WORKSPACE, List.of("naming", "drafted"))).isEqualTo(Map.of("naming", 2L));
    }

    @Test
    void shouldNameThePracticesInUseInTheOrderOfPracticesAndLeaveOutADraft() {
        var answer = new LinkedHashMap<Long, PresentPractice>();
        answer.put(4L, practice(4L, "board-a", "ACTIVE"));
        answer.put(3L, practice(3L, "board-b", "DRAFT"));
        answer.put(2L, practice(2L, "board-c", "STOPPED"));
        when(present.practices(WORKSPACE, Set.of(2L, 3L, 4L))).thenReturn(answer);

        assertThat(adapter.slugsInUse(WORKSPACE, Set.of(2L, 3L, 4L)))
                .containsExactly(Map.entry(4L, "board-a"), Map.entry(2L, "board-c"));
    }

    @Test
    void shouldPassOnTheHoldOfAPracticeInUse() {
        when(locks.holdInUse(WORKSPACE, 2L))
                .thenReturn(Optional.of(new PracticeLocks.HeldPractice("board", "team.board")));
        when(locks.holdInUse(WORKSPACE, 3L)).thenReturn(Optional.empty());

        assertThat(adapter.holdInUse(WORKSPACE, 2L)).contains(new HeldPractice("board", "team.board"));
        assertThat(adapter.holdInUse(WORKSPACE, 3L)).isEmpty();
    }

    private static PresentPractice practice(long id, String slug, String state) {
        var version = PracticeContractFixtures.version(id * 10, 1, slug, null);
        return new PresentPractice(
                id,
                slug,
                0,
                null,
                !state.equals("DRAFT"),
                state,
                "scm.pull_request",
                false,
                new PracticeFeedbackMode.FollowsWorkspace(),
                null,
                version);
    }

    @Test
    void shouldRefuseTeamWorkWhenTheKindHasNoReviewableDescriptor(@Mock ItemDescriptor storageOnly) {
        when(storageOnly.reviewable()).thenReturn(false);
        when(descriptors.descriptorFor(new ItemKind("team.model"))).thenReturn(Optional.of(storageOnly));

        assertThat(adapter.review(WORKSPACE, "team.model", List.of(2L))).isEqualTo(new Verdict(false, List.of()));
        verifyNoInteractions(practices, gate);
    }

    @Test
    void shouldRefuseTeamWorkWhenTheKindIsNotTeamWork(@Mock ItemDescriptor repository) {
        when(repository.reviewable()).thenReturn(true);
        when(descriptors.descriptorFor(new ItemKind("github.pull_request"))).thenReturn(Optional.of(repository));

        assertThat(adapter.review(WORKSPACE, "github.pull_request", List.of(2L)))
                .isEqualTo(new Verdict(false, List.of()));
        verifyNoInteractions(practices, gate);
    }

    @Test
    void shouldNameUnreviewedPracticesInSlugOrderWhenTheGateNeverSelectsThem(
            @Mock ItemDescriptor board,
            @Mock PracticeFacts zeta,
            @Mock PracticeFacts alpha,
            @Mock PracticeFacts reviewed,
            @Mock PracticeDefinition definition) {
        when(board.reviewable()).thenReturn(true);
        when(descriptors.descriptorFor(new ItemKind("team.board"))).thenReturn(Optional.of(board));
        when(zeta.slug()).thenReturn("zeta");
        when(alpha.slug()).thenReturn("alpha");
        when(practices.inUseById(WORKSPACE, Set.of(2L, 3L, 4L))).thenReturn(Map.of(2L, zeta, 3L, reviewed, 4L, alpha));
        when(gate.selectable(zeta, board)).thenReturn(Optional.empty());
        when(gate.selectable(alpha, board)).thenReturn(Optional.empty());
        when(gate.selectable(reviewed, board)).thenReturn(Optional.of(definition));

        assertThat(adapter.review(WORKSPACE, "team.board", List.of(2L, 3L, 4L)))
                .isEqualTo(new Verdict(true, List.of("alpha", "zeta")));
    }
}
