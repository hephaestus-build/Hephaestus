package de.tum.cit.aet.hephaestus.accounts.account.auth;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.account.spi.AccountContactQuery;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** In-module implementation of {@link AccountContactQuery} over the {@link Account} aggregate. */
@ConditionalOnServerRole
@Service
@WorkspaceAgnostic("Contact lookups are account-scoped")
public class AccountContactQueryService implements AccountContactQuery {

    private final AccountRepository accountRepository;

    public AccountContactQueryService(AccountRepository accountRepository) {
        this.accountRepository = accountRepository;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean lockForNotification(long accountId, boolean addressedRecipient) {
        return accountRepository
                .lockStatusForShare(accountId)
                .map(status -> status.equals(Account.Status.ACTIVE.name())
                        || status.equals(Account.Status.UNCLAIMED.name())
                        || (!addressedRecipient && status.equals(Account.Status.BLOCKED.name())))
                .orElse(false);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<String> activeVerifiedPrimaryEmail(long accountId) {
        return accountRepository
                .findById(accountId)
                .filter(account -> account.getStatus() == Account.Status.ACTIVE)
                .filter(account -> account.getPrimaryEmailVerifiedAt() != null)
                .flatMap(account -> Optional.ofNullable(account.getPrimaryEmail()));
    }

    @Override
    @Transactional(readOnly = true)
    public List<Long> activeVerifiedAdministratorIds() {
        return accountRepository.findActiveVerifiedAdministratorIds();
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<String> activeVerifiedAdministratorEmail(long accountId) {
        return accountRepository.findActiveVerifiedAdministratorEmail(accountId);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<String> verifiedPrimaryEmail(long accountId) {
        return accountRepository
                .findById(accountId)
                .filter(account -> account.getPrimaryEmailVerifiedAt() != null)
                .flatMap(account -> Optional.ofNullable(account.getPrimaryEmail()));
    }
}
