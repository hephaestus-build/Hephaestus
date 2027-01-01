package de.tum.cit.aet.hephaestus.accounts.auth;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountRoleHold;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
class AccountRoleHoldService implements AccountRoleHold {
    private final AccountRepository accounts;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean holdOrganizationAdmin(long accountId) {
        return accounts.lockOrganizationAdminForShare(accountId).orElse(false);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public HeldRole hold(long accountId) {
        return accounts.lockActiveRoleForShare(accountId)
                .map(role -> role.equals(Account.AppRole.APP_ADMIN.name()) ? HeldRole.INSTANCE_ADMIN : HeldRole.USER)
                .orElse(HeldRole.NOT_ACTIVE);
    }
}
