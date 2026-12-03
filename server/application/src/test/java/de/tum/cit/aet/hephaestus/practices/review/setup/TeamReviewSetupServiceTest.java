package de.tum.cit.aet.hephaestus.practices.review.setup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.core.audit.spi.ConfigAuditPort;
import de.tum.cit.aet.hephaestus.integration.core.framework.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.integration.core.spi.ItemKind;
import de.tum.cit.aet.hephaestus.integration.core.spi.ProjectTeamMembership;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspace.spi.WorkspaceLocks;
import de.tum.cit.aet.hephaestus.workspace.spi.WorkspaceQueries;
import de.tum.cit.aet.hephaestus.workspace.spi.WorkspaceQueries.ReviewFeatures;
import de.tum.cit.aet.hephaestus.workspace.spi.WorkspaceQueries.ReviewWorkspace;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

class TeamReviewSetupServiceTest extends BaseUnitTest {

    @Mock
    private ReviewSetupRepository setups;

    @Mock
    private ProjectTeamMembership teams;

    @Mock
    private WorkspaceLocks workspaceLocks;

    @Mock
    private WorkspaceQueries workspaces;

    @Mock
    private ConfigAuditPort audit;

    @Mock
    private ItemDescriptorRegistry descriptors;

    @InjectMocks
    private TeamReviewSetupService service;

    @Test
    void shouldRefuseToOfferAnActivePracticeForAStorageOnlyTeamKind(
            @Mock ReviewWorkspace workspace, @Mock ReviewSetupRepository.HeldPractice practice) {
        long workspaceId = 1L;
        long practiceId = 2L;
        UUID teamId = UUID.randomUUID();
        UUID key = UUID.randomUUID();
        when(workspaceLocks.holdActive(workspaceId)).thenReturn(true);
        when(workspaces.findById(workspaceId)).thenReturn(Optional.of(workspace));
        when(workspace.features()).thenReturn(new ReviewFeatures(true, true, true, true));
        when(teams.holdForChange(workspaceId, teamId)).thenReturn(true);
        when(setups.findByRequestKey(workspaceId, key)).thenReturn(Optional.empty());
        when(setups.holdActivePractice(workspaceId, practiceId)).thenReturn(Optional.of(practice));
        when(practice.getKind()).thenReturn("team.model");
        when(descriptors.descriptorFor(new ItemKind("team.model"))).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.offer(workspaceId, teamId, practiceId, key))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        refusal -> assertThat(refusal.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT));
        verifyNoMoreInteractions(setups, audit);
    }
}
