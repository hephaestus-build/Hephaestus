package de.tum.cit.aet.hephaestus.accounts.account.auth;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.account.spi.AccountRoleHold;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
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
