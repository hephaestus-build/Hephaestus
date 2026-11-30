package de.tum.cit.aet.hephaestus.core.auth;

import de.tum.cit.aet.hephaestus.core.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.core.authority.spi.AccountGenerations;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import java.util.OptionalLong;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The person's authorization generation. The database raises it when the account leaves active, whichever writer moves
 * it ({@code account_status_narrows_authority}).
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class AccountAuthorityGenerations implements AccountGenerations {

    private final AccountRepository accounts;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public OptionalLong holdActive(long accountId) {
        return accounts.lockActiveAuthorityGeneration(accountId)
                .map(OptionalLong::of)
                .orElseGet(OptionalLong::empty);
    }
}
