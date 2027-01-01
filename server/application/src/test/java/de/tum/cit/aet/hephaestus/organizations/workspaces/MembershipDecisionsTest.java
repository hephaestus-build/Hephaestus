package de.tum.cit.aet.hephaestus.organizations.workspaces;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.accounts.identities.people.People;
import de.tum.cit.aet.hephaestus.accounts.signin.spi.WorkspaceOwnerChangeAssurance;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContextHolder;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceRequest;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.time.Clock;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

class MembershipDecisionsTest extends BaseUnitTest {

    private static final long OWNER = 11L;

    private final MembershipRepository memberships = mock(MembershipRepository.class);
    private final MembershipDecisions decisions = new MembershipDecisions(
            memberships,
            mock(People.class),
            Clock.systemUTC(),
            new StaticListableBeanFactory().getBeanProvider(WorkspaceOwnerChangeAssurance.class));

    @AfterEach
    void closeRequest() {
        WorkspaceRequest.close();
    }

    @Test
    void shouldManageRolesOnlyInTheWorkspaceThatThePersonOpened() {
        var opened = workspace(7L);
        var other = workspace(8L);
        lenient().when(memberships.findStandingRole(7L, OWNER)).thenReturn(Optional.of(WorkspaceRole.OWNER));
        lenient().when(memberships.findStandingRole(8L, OWNER)).thenReturn(Optional.of(WorkspaceRole.OWNER));
        WorkspaceRequest.open(OWNER, opened, WorkspaceRole.OWNER);

        assertThat(decisions.actor(opened).manages()).containsExactlyInAnyOrder(WorkspaceRole.values());
        assertThat(decisions.actor(other).manages()).isEmpty();
        WorkspaceContextHolder.clearContext();
        assertThat(decisions.actor(opened).manages())
                .as("a request that opened no workspace")
                .isEmpty();
    }

    private static Workspace workspace(long id) {
        var workspace = WorkspaceTestFixtures.activeWorkspace("workspace-" + id);
        workspace.setId(id);
        return workspace;
    }
}
