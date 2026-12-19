package de.tum.cit.aet.hephaestus.reviews.practices.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.integration.core.framework.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.practices.PracticeDefinition;
import de.tum.cit.aet.hephaestus.practices.PracticeRepository;
import de.tum.cit.aet.hephaestus.practices.model.Practice;
import de.tum.cit.aet.hephaestus.practices.model.PracticeState;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemKind;
import de.tum.cit.aet.hephaestus.workspaces.practices.spi.TeamReviewSetupPractices.Verdict;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.mockito.InjectMocks;
import org.mockito.Mock;

class TeamReviewSetupPracticesAdapterTest extends BaseUnitTest {

    private static final long WORKSPACE = 1L;

    @Mock
    private PracticeRepository practices;

    @Mock
    private ItemDescriptorRegistry descriptors;

    @Mock
    private ReviewGate gate;

    @InjectMocks
    private TeamReviewSetupPracticesAdapter adapter;

    @Test
    void shouldReturnOnlyPracticesInUseWhenSlugsNameOthers(@Mock Practice active, @Mock Practice draft) {
        when(active.getState()).thenReturn(PracticeState.ACTIVE);
        when(active.getSlug()).thenReturn("naming");
        when(active.getId()).thenReturn(2L);
        when(draft.getState()).thenReturn(PracticeState.DRAFT);
        when(practices.findByWorkspaceIdAndSlugIn(WORKSPACE, List.of("naming", "drafted")))
                .thenReturn(List.of(active, draft));

        assertThat(adapter.inUse(WORKSPACE, List.of("naming", "drafted"))).isEqualTo(Map.of("naming", 2L));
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
            @Mock Practice zeta,
            @Mock Practice alpha,
            @Mock Practice reviewed,
            @Mock PracticeDefinition definition) {
        when(board.reviewable()).thenReturn(true);
        when(descriptors.descriptorFor(new ItemKind("team.board"))).thenReturn(Optional.of(board));
        when(zeta.getSlug()).thenReturn("zeta");
        when(alpha.getSlug()).thenReturn("alpha");
        when(practices.findByWorkspaceIdAndIdIn(WORKSPACE, List.of(2L, 3L, 4L)))
                .thenReturn(List.of(zeta, reviewed, alpha));
        when(gate.selectable(zeta, board)).thenReturn(Optional.empty());
        when(gate.selectable(alpha, board)).thenReturn(Optional.empty());
        when(gate.selectable(reviewed, board)).thenReturn(Optional.of(definition));

        assertThat(adapter.review(WORKSPACE, "team.board", List.of(2L, 3L, 4L)))
                .isEqualTo(new Verdict(true, List.of("alpha", "zeta")));
    }
}
