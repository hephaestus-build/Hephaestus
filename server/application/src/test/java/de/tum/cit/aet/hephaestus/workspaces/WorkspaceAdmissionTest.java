package de.tum.cit.aet.hephaestus.workspaces;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import java.util.EnumSet;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class WorkspaceAdmissionTest extends BaseUnitTest {

    /** Each line names roles, separated by spaces: those that someone holds, and those that they manage. */
    @ParameterizedTest
    @CsvSource({
        "OWNER,  false, OWNER ADMIN MEMBER",
        "OWNER,  true,  OWNER ADMIN MEMBER",
        "ADMIN,  false, ADMIN MEMBER",
        "ADMIN,  true,  ADMIN MEMBER",
        "MEMBER, false, ''",
        "MEMBER, true,  ADMIN MEMBER",
        "'',     false, ''",
        "'',     true,  ''"
    })
    void shouldManageEveryRoleAsAnOwnerAndEveryOtherRoleAsAnAdmin(String held, boolean instanceAdmin, String managed) {
        assertThat(WorkspaceAdmission.managedRoles(roles(held), instanceAdmin)).isEqualTo(roles(managed));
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
