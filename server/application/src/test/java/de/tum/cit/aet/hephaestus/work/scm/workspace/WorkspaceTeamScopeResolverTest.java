package de.tum.cit.aet.hephaestus.work.scm.workspace;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.TestEntities;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.Team;
import org.junit.jupiter.api.Test;

class WorkspaceTeamScopeResolverTest extends BaseUnitTest {

    @Test
    void shouldHoldTheTeamsOfTheLinkedOrganizationAndNotThoseOfTheOneAtTheStoredPath() {
        WorkspaceTeamScope scope = new WorkspaceTeamScopeResolver().resolve(5L).orElseThrow();

        assertThat(scope.contains(team(5L, "course/renamed"))).isTrue();
        assertThat(scope.contains(team(6L, "course/intro"))).isFalse();
    }

    @Test
    void shouldHoldNoTeamsWithoutALinkedOrganization() {
        assertThat(new WorkspaceTeamScopeResolver().resolve(null)).isEmpty();
    }

    private static Team team(long organizationId, String login) {
        Team team = new Team();
        team.setOrganization(TestEntities.organization(organizationId, login));
        return team;
    }
}
