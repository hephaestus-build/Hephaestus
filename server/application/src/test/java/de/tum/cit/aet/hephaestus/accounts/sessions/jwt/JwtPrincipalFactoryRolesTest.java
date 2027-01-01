package de.tum.cit.aet.hephaestus.accounts.sessions.jwt;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.Objects;
import org.junit.jupiter.api.Test;

class JwtPrincipalFactoryRolesTest extends BaseUnitTest {

    private final JwtPrincipalFactory factory = new JwtPrincipalFactory();

    private Account active(long id, Account.AppRole role) {
        Account account = new Account("Test " + id);
        account.setId(id);
        account.setAppRole(role);
        return account;
    }

    @Test
    void appAdminGetsNamespacedAppAdminAuthorityNotLegacyAdmin() {
        assertThat(principal(active(1L, Account.AppRole.APP_ADMIN)).roles())
                .contains("app_admin")
                .doesNotContain("admin");
    }

    @Test
    void regularUserHasNeitherAdminAuthority() {
        assertThat(principal(active(2L, Account.AppRole.USER)).roles()).doesNotContain("app_admin", "admin");
    }

    @Test
    void shouldGrantEachRoleIndependently() {
        var account = active(3, Account.AppRole.USER);
        account.setOrganizationAdmin(true);
        assertThat(principal(account).roles()).containsExactly("organization_admin");
        account.setAppRole(Account.AppRole.APP_ADMIN);
        assertThat(principal(account).roles()).containsExactlyInAnyOrder("app_admin", "organization_admin");
        account.setOrganizationAdmin(false);
        assertThat(principal(account).roles()).containsExactly("app_admin");
    }

    private JwtPrincipal principal(Account account) {
        return factory.forAuthority(Objects.requireNonNull(account.getId()), IssuanceAuthorityFixture.of(account));
    }
}
