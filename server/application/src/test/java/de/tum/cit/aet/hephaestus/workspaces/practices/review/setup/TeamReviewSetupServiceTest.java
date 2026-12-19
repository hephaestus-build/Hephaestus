package de.tum.cit.aet.hephaestus.workspaces.practices.review.setup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.core.audit.spi.ConfigAuditPort;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.integration.core.spi.ProjectTeamMembership;
import de.tum.cit.aet.hephaestus.workspaces.practices.spi.TeamReviewSetupPractices;
import de.tum.cit.aet.hephaestus.workspaces.practices.spi.TeamReviewSetupPractices.Verdict;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceQueries;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceQueries.ReviewFeatures;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceQueries.ReviewWorkspace;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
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
    private TeamReviewSetupPractices practices;

    @InjectMocks
    private TeamReviewSetupService service;

    private static final long WORKSPACE = 1L;
    private final UUID teamId = UUID.randomUUID();
    private final UUID key = UUID.randomUUID();

    @BeforeEach
    void holdTeam(@Mock ReviewWorkspace workspace) {
        when(workspaceLocks.holdActive(WORKSPACE)).thenReturn(true);
        when(workspaces.findById(WORKSPACE)).thenReturn(Optional.of(workspace));
        when(workspace.features()).thenReturn(new ReviewFeatures(true, true, true, true));
        when(teams.holdForChange(WORKSPACE, teamId)).thenReturn(true);
    }

    private void offerIsNew() {
        when(setups.findByRequestKey(WORKSPACE, key)).thenReturn(Optional.empty());
    }

    @Test
    void shouldHoldPracticesInIdOrderAndRefuseDifferentKindsOfTeamWork(
            @Mock ReviewSetupRepository.HeldPractice board, @Mock ReviewSetupRepository.HeldPractice model) {
        offerIsNew();
        when(setups.holdActivePractice(WORKSPACE, 2L)).thenReturn(Optional.of(board));
        when(setups.holdActivePractice(WORKSPACE, 3L)).thenReturn(Optional.of(model));
        when(board.getKind()).thenReturn("team.board");
        when(model.getKind()).thenReturn("team.model");

        assertThatThrownBy(() -> service.offer(WORKSPACE, teamId, List.of(3L, 2L), key))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        refusal -> assertThat(refusal.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT));

        var locks = inOrder(setups);
        locks.verify(setups).holdActivePractice(WORKSPACE, 2L);
        locks.verify(setups).holdActivePractice(WORKSPACE, 3L);
        verifyNoMoreInteractions(setups, practices, audit);
    }

    @Test
    void shouldRefuseToOfferAnActivePracticeForAStorageOnlyTeamKind(@Mock ReviewSetupRepository.HeldPractice practice) {
        offerIsNew();
        long practiceId = 2L;
        when(setups.holdActivePractice(WORKSPACE, practiceId)).thenReturn(Optional.of(practice));
        when(practice.getKind()).thenReturn("team.model");
        when(practices.review(WORKSPACE, "team.model", List.of(practiceId))).thenReturn(new Verdict(false, List.of()));

        assertThatThrownBy(() -> service.offer(WORKSPACE, teamId, List.of(practiceId), key))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        refusal -> assertThat(refusal.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT));
        verifyNoMoreInteractions(setups, audit);
    }

    @Test
    void shouldNameTheUnreviewedPracticesAfterHoldingThemWhenTheGateNeverSelectsThem(
            @Mock ReviewSetupRepository.HeldPractice board) {
        offerIsNew();
        when(setups.holdActivePractice(WORKSPACE, 2L)).thenReturn(Optional.of(board));
        when(board.getKind()).thenReturn("team.board");
        when(practices.review(WORKSPACE, "team.board", List.of(2L))).thenReturn(new Verdict(true, List.of("naming")));

        assertThatThrownBy(() -> service.offer(WORKSPACE, teamId, List.of(2L), key))
                .isInstanceOfSatisfying(ResponseStatusException.class, refusal -> {
                    assertThat(refusal.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(refusal.getReason())
                            .isEqualTo("Hephaestus does not review these practices on this team work: naming."
                                    + " Choose practices that Hephaestus reviews.");
                });

        var order = inOrder(setups, practices);
        order.verify(setups).holdActivePractice(WORKSPACE, 2L);
        order.verify(practices).review(WORKSPACE, "team.board", List.of(2L));
        verifyNoMoreInteractions(audit);
    }

    @Test
    void shouldRefuseAnUnknownSlugBeforeHoldingAnyPracticeWhenSettingBySlug() {
        when(practices.inUse(WORKSPACE, List.of("naming", "missing"))).thenReturn(Map.of("naming", 2L));

        assertThatThrownBy(() -> service.set(WORKSPACE, teamId, List.of("naming", "missing")))
                .isInstanceOfSatisfying(ResponseStatusException.class, refusal -> {
                    assertThat(refusal.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
                    assertThat(refusal.getReason()).isEqualTo("These slugs name no practice in use: missing.");
                });
        verifyNoMoreInteractions(audit);
    }
}
