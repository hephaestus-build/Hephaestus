package de.tum.cit.aet.hephaestus.accounts.auth.oauth;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.PeopleRegistry;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Instant;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@ConditionalOnServerRole
@Component
public class AccountJitCreator {

    private final AccountRepository accountRepository;
    private final PeopleRegistry people;

    public AccountJitCreator(AccountRepository accountRepository, PeopleRegistry people) {
        this.accountRepository = accountRepository;
        this.people = people;
    }

    @Transactional
    public Account create(Account account, Identity link, @Nullable Instant providerAccountCreatedAt) {
        var key = PersonIdentity.of(link.getProviderId(), link.getProviderUserKey(), link.getTeamKey());
        long id = people.ensureHuman(key, account.getDisplayName()).requireAccountId();
        var saved = accountRepository.findById(id).orElseThrow();
        boolean unclaimed = saved.getStatus() == Account.Status.UNCLAIMED;
        people.claim(key, providerAccountCreatedAt);
        if (unclaimed) {
            saved.setDisplayName(account.getDisplayName());
            String email = account.getPrimaryEmail();
            if (email != null) {
                accountRepository.lockContactEmail(email);
                if (!accountRepository.existsByPrimaryEmailIgnoreCaseAndPrimaryEmailVerifiedAtIsNotNull(email)) {
                    saved.setPrimaryEmail(email);
                    saved.setPrimaryEmailVerifiedAt(account.getPrimaryEmailVerifiedAt());
                }
            }
        }
        return accountRepository.saveAndFlush(saved);
    }
}
