package de.tum.cit.aet.hephaestus.accounts.core.auth;

import de.tum.cit.aet.hephaestus.accounts.core.auth.spi.AccountSummaryQuery;
import de.tum.cit.aet.hephaestus.core.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.accounts.core.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.core.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonProcessingSuppression;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@WorkspaceAgnostic("Accounts are instance principals; a name lookup spans workspaces by design")
@RequiredArgsConstructor
class AccountSummaryQueryService implements AccountSummaryQuery {
    private final AccountRepository accounts;
    private final PersonProcessingSuppression suppression;

    @Override
    @Transactional(readOnly = true)
    public Map<Long, AccountSummary> findAllByIds(Collection<Long> accountIds) {
        if (accountIds.isEmpty()) return Map.of();
        // Rows first: an erasure admitted between the two reads is then still caught by the suppression read.
        var matches = accounts.findAllById(accountIds);
        var suppressed = suppression.suppressedAccountIds(accountIds);
        return summaries(matches.stream()
                .filter(account -> !suppressed.contains(account.getId()))
                .toList());
    }

    @Override
    @Transactional(readOnly = true)
    public Map<Long, AccountSummary> findAllToRedact(Collection<Long> accountIds) {
        if (accountIds.isEmpty()) return Map.of();
        return summaries(accounts.findAllByIdInAndStatusNot(accountIds, Account.Status.DELETED));
    }

    private static Map<Long, AccountSummary> summaries(List<Account> matches) {
        return matches.stream()
                .map(a ->
                        new AccountSummary(Objects.requireNonNull(a.getId()), a.getDisplayName(), a.getPrimaryEmail()))
                .collect(Collectors.toMap(AccountSummary::id, s -> s));
    }
}
