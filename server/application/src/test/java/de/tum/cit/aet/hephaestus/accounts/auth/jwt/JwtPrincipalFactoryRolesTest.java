package de.tum.cit.aet.hephaestus.accounts.auth.jwt;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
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

    private JwtPrincipal principal(Account account) {
        return factory.forAuthority(Objects.requireNonNull(account.getId()), IssuanceAuthorityFixture.of(account));
    }
}
