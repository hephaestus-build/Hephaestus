package de.tum.cit.aet.hephaestus.organizations.workspaces;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.EnumSet;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class WorkspaceAdmissionTest extends BaseUnitTest {

    /** Each line names roles, separated by spaces: those that someone holds, and those that they manage. */
    @ParameterizedTest
    @CsvSource({"OWNER,  OWNER ADMIN MEMBER", "ADMIN,  ADMIN MEMBER", "MEMBER, ''", "'',     ''"})
    void shouldManageEveryRoleAsAnOwnerAndEveryOtherRoleAsAnAdmin(String held, String managed) {
        assertThat(WorkspaceAdmission.managedRoles(roles(held))).isEqualTo(roles(managed));
    }

    private static EnumSet<WorkspaceRole> roles(String names) {
        var roles = EnumSet.noneOf(WorkspaceRole.class);
        Stream.of(names.split(" "))
                .filter(name -> !name.isEmpty())
                .map(WorkspaceRole::valueOf)
                .forEach(roles::add);
        return roles;
    }
}
