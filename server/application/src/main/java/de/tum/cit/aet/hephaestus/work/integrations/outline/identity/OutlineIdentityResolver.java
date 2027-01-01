package de.tum.cit.aet.hephaestus.work.integrations.outline.identity;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountMembershipQuery;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Resolves authors at projection time so later identity linking is reflected without rewriting documents.
 * Server, team and subject identify the provider account; workspace membership bounds attribution.
 */
@Component
@ConditionalOnProperty(name = "hephaestus.integration.outline.enabled", havingValue = "true", matchIfMissing = false)
public class OutlineIdentityResolver {

    private final AccountIdentityQuery accountIdentityQuery;
    private final AccountMembershipQuery workspaceMembershipQuery;

    public OutlineIdentityResolver(
            AccountIdentityQuery accountIdentityQuery, AccountMembershipQuery workspaceMembershipQuery) {
        this.accountIdentityQuery = accountIdentityQuery;
        this.workspaceMembershipQuery = workspaceMembershipQuery;
    }

    @Transactional(readOnly = true)
    public Optional<Long> resolveAccountId(
            long workspaceId, long serverId, @Nullable String teamId, String outlineSubject) {
        if (outlineSubject.isBlank() || serverId <= 0) {
            return Optional.empty();
        }
        return accountIdentityQuery
                .resolveAccountId(serverId, outlineSubject, teamId)
                .filter(accountId -> workspaceMembershipQuery.membershipsForAccount(accountId).stream()
                        .anyMatch(view -> view.workspaceId() == workspaceId));
    }
}
