package de.tum.cit.aet.hephaestus.accounts.sessions.jwt;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;

/** The locked-row projection {@link JwtPrincipalFactory#forAuthority} reads, taken from an account. */
final class IssuanceAuthorityFixture {

    private IssuanceAuthorityFixture() {}

    static AccountRepository.IssuanceAuthority of(Account account) {
        return new AccountRepository.IssuanceAuthority() {
            @Override
            public String getStatus() {
                return account.getStatus().name();
            }

            @Override
            public boolean isOrganizationAdmin() {
                return account.isOrganizationAdmin();
            }

            @Override
            public String getAppRole() {
                return account.getAppRole().name();
            }
        };
    }
}
