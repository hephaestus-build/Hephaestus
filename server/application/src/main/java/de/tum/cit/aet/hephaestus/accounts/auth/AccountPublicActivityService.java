package de.tum.cit.aet.hephaestus.accounts.auth;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountPublicActivity;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.Collection;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@WorkspaceAgnostic("An account's public activity choice applies in every workspace")
class AccountPublicActivityService implements AccountPublicActivity {
    private final AccountRepository accounts;

    @Override
    @Transactional(readOnly = true)
    public boolean visible(long accountId) {
        return accounts.findById(accountId)
                .orElseThrow(() -> new EntityNotFoundException("Account", accountId))
                .isPublicActivityVisible();
    }

    @Override
    @Transactional(readOnly = true)
    public Set<Long> visibleAmong(Collection<Long> accountIds) {
        return accounts.findAllById(accountIds).stream()
                .filter(Account::isPublicActivityVisible)
                .map(Account::getId)
                .collect(Collectors.toUnmodifiableSet());
    }

    @Override
    @Transactional
    public boolean setVisible(long accountId, boolean visible) {
        var account = accounts.findByIdForUpdate(accountId)
                .orElseThrow(() -> new EntityNotFoundException("Account", accountId));
        account.setPublicActivityVisible(visible);
        accounts.flush();
        accounts.forgetPublicActivityHiddenByDefault(accountId);
        if (visible) {
            accounts.clearLinkedPublicActivityObjections(accountId);
        } else {
            accounts.retainPublicActivityObjections(accountId);
        }
        return visible;
    }
}
