package de.tum.cit.aet.hephaestus.accounts.account.adapter;

import de.tum.cit.aet.hephaestus.accounts.account.authority.spi.AccountGenerations;
import de.tum.cit.aet.hephaestus.accounts.account.authority.spi.Hold;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.OptionalLong;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The person's authorization generation. The database raises it when the account leaves active, whichever writer moves
 * it ({@code account_status_narrows_authority}), and when an identity link leaves it ({@code
 * identity_unlink_narrows_authority}).
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class AccountAuthorityGenerations implements AccountGenerations {

    private final AccountRepository accounts;
    private final IdentityRepository identities;

    /** In the caller's transaction when there is one. */
    @Override
    @Transactional(readOnly = true)
    public OptionalLong active(long accountId) {
        return accounts.findActiveAuthorityGeneration(accountId)
                .map(OptionalLong::of)
                .orElseGet(OptionalLong::empty);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Hold<Long> holdActive(long accountId) {
        return lockActive(accountId);
    }

    /**
     * Two statements, the lock first. An unlink that committed while the lock statement ran is not in that statement's
     * snapshot of the link, but it is in the next statement's.
     */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Hold<Long> holdLinked(long accountId, long serverId, String subject, String providerTeamId) {
        Hold<Long> generation = lockActive(accountId);
        if (!(generation instanceof Hold.Held<Long>)) return generation;
        return identities.isActiveLink(accountId, serverId, subject, providerTeamId) ? generation : Hold.missing();
    }

    private Hold<Long> lockActive(long accountId) {
        return Hold.skipped(accounts.lockActiveAuthorityGeneration(accountId), () -> accounts.isActive(accountId));
    }
}
