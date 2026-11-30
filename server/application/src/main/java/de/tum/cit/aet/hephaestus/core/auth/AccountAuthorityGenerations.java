package de.tum.cit.aet.hephaestus.core.auth;

import de.tum.cit.aet.hephaestus.core.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.core.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.core.authority.spi.AccountGenerations;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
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

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public OptionalLong holdActive(long accountId) {
        return lockActive(accountId);
    }

    /**
     * Two statements, the lock first. An unlink that committed while the lock statement ran is not in that statement's
     * snapshot of the link, but it is in the next statement's.
     */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public OptionalLong holdLinked(long accountId, long providerId, String subject, String teamKey) {
        OptionalLong generation = lockActive(accountId);
        if (generation.isEmpty() || !identities.isActiveLink(accountId, providerId, subject, teamKey)) {
            return OptionalLong.empty();
        }
        return generation;
    }

    private OptionalLong lockActive(long accountId) {
        return accounts.lockActiveAuthorityGeneration(accountId)
                .map(OptionalLong::of)
                .orElseGet(OptionalLong::empty);
    }
}
