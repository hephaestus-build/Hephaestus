package de.tum.cit.aet.hephaestus.accounts.sessions.auth;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.account.spi.AccountIssuanceHolds;
import de.tum.cit.aet.hephaestus.accounts.sessions.jwt.IssuedJwtRepository;
import de.tum.cit.aet.hephaestus.platform.runtime.time.ControlledClock;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Clock;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@WorkspaceAgnostic("Account status and session validity span all workspaces")
@RequiredArgsConstructor
class SessionIssuanceHolds implements AccountIssuanceHolds {
    private final AccountRepository accounts;
    private final IssuedJwtRepository tokens;
    private final Clock clock;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean holdActiveAccount(long accountId) {
        return accounts.lockStatusForShare(accountId)
                .map(Account.Status.ACTIVE.name()::equals)
                .orElse(false);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public IssuanceHold tryHoldForIssuance(long accountId) {
        return holdAccount(accountId);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public IssuanceHold tryHoldForIssuance(long accountId, UUID sessionTokenId) {
        var hold = holdAccount(accountId);
        if (hold != IssuanceHold.HELD) return hold;
        return tokens.findActive(
                                sessionTokenId,
                                ControlledClock.operationalClock(clock).instant())
                        .isPresent()
                ? IssuanceHold.HELD
                : IssuanceHold.SESSION_ENDED;
    }

    /** The share lock of every issuance, without waiting; both holds run it in the caller's transaction. */
    private IssuanceHold holdAccount(long accountId) {
        var status = accounts.tryLockStatusForShare(accountId);
        if (status.isEmpty())
            return accounts.existsById(accountId) ? IssuanceHold.BUSY : IssuanceHold.ACCOUNT_NOT_ACTIVE;
        return Account.Status.ACTIVE.name().equals(status.get()) ? IssuanceHold.HELD : IssuanceHold.ACCOUNT_NOT_ACTIVE;
    }
}
