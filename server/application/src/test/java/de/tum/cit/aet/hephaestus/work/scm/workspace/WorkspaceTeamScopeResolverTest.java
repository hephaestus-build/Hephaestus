package de.tum.cit.aet.hephaestus.work.scm.workspace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.TestEntities;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.Organization;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.Team;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;

class WorkspaceTeamScopeResolverTest extends BaseUnitTest {

    @Mock
    private OrganizationRepository organizations;

    @Test
    void shouldHoldTheTeamsOfTheLinkedOrganizationAndNotThoseAtThePathThatTheWorkspaceStored() {
        Organization organization = TestEntities.organization(5L, "course/renamed");
        organization.setProviderId(10L);
        when(organizations.findById(5L)).thenReturn(Optional.of(organization));
        Workspace workspace = TestEntities.workspace(1L);
        workspace.setAccountLogin("course/intro");
        workspace.setOrganizationId(5L);

        WorkspaceTeamScope scope = new WorkspaceTeamScopeResolver(new WorkspaceOrganizationLookup(organizations))
                .resolve(workspace)
                .orElseThrow();

        assertThat(scope.contains(team("course/renamed"))).isTrue();
        assertThat(scope.contains(team("course/intro"))).isFalse();
    }

    @Test
    void shouldHoldNoTeamsWithoutALinkedOrganization() {
        Workspace workspace = TestEntities.workspace(1L);
        workspace.setAccountLogin("course/intro");

        assertThat(new WorkspaceTeamScopeResolver(new WorkspaceOrganizationLookup(organizations)).resolve(workspace))
                .isEmpty();
    }

    private static Team team(String organization) {
        Team team = new Team();
        team.setProviderId(10L);
        team.setOrganization(organization);
        return team;
    }
}
