package de.tum.cit.aet.hephaestus.accounts.privacy;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentityResolver;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ProviderPersonLookup;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * The name and the logins of the person of a request, so that an administrator can check the IDs (ADR 0197, amendment of
 * 2026-12-24). They are read for each answer and written nowhere from here.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class PersonDataNames {
    private final AccountRepository accounts;
    private final PersonIdentityResolver resolver;
    private final List<ProviderPersonLookup> people;

    /** Null for an account that is deleted, whose name is a stand-in. */
    @Nullable
    String accountName(long accountId) {
        return accounts.findById(accountId)
                .filter(account -> account.getStatus() != Account.Status.DELETED)
                .map(Account::getDisplayName)
                .orElse(null);
    }

    /** The login of exactly this identity, never of another one of the person. Null if Hephaestus knows none. */
    @Nullable
    String login(PersonIdentity identity) {
        return resolver.providers().stream()
                .filter(provider -> provider.id() == identity.providerId())
                .flatMap(provider ->
                        people.stream().filter(lookup -> lookup.providerTypes().contains(provider.type())))
                .map(lookup -> lookup.shownLogin(identity))
                .flatMap(Optional::stream)
                .findFirst()
                .orElse(null);
    }
}
