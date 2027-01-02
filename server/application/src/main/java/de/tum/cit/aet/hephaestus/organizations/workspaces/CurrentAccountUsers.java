package de.tum.cit.aet.hephaestus.organizations.workspaces;

import de.tum.cit.aet.hephaestus.accounts.account.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.GitProviderRegistry.ActorProfile;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Resolves account-owned SCM actors by verified provider subject. Usernames can be reassigned and
 * cached actor references can become stale, so neither is identity evidence.
 */
@Component
public class CurrentAccountUsers {

    private final GitProviderRegistry providers;

    public CurrentAccountUsers(GitProviderRegistry providers) {
        this.providers = providers;
    }

    /** Resolve the authenticated account; absent or unlinked accounts own no SCM actors. */
    @Transactional(readOnly = true)
    public List<ActorProfile> resolve() {
        return SecurityUtils.getCurrentAccountId()
                .map(this::resolveAccountUsers)
                .orElseGet(List::of);
    }

    private List<ActorProfile> resolveAccountUsers(Long accountId) {
        // Keep linking order: a newly linked identity must not change an existing representative actor.
        Map<Long, ActorProfile> byId = new LinkedHashMap<>();
        providers.accountActors(accountId).forEach(actor -> byId.putIfAbsent(actor.actorId(), actor));
        return List.copyOf(byId.values());
    }
}
