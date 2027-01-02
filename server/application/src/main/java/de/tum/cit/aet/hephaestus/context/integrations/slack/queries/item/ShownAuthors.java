package de.tum.cit.aet.hephaestus.context.integrations.slack.queries.item;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.context.queries.people.PersonKeys;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * The names that a reader gets for the authors of a stored thread. The stored thread has the name from the time when it
 * was read for a review, and a member can be hidden or gone since then.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ShownAuthors {
    private final GitProviderRegistry providers;
    private final AccountIdentityQuery identities;
    private final PersonKeys people;

    /** By Slack user: the name of a member whom the workspace shows now, and whose account linked that user then and now. */
    Map<String, String> names(long workspaceId, String teamId, JsonNode messages) {
        var wrote = new HashMap<String, String>();
        for (var row : messages) {
            String account = row.path("accountId").asString("");
            if (!account.isBlank()) wrote.put(row.path("author").asString(""), account);
        }
        var provider = providers.findServerId("SLACK", "https://slack.com");
        if (wrote.isEmpty() || provider.isEmpty()) return Map.of();
        var standing = people.standing(workspaceId, List.of());
        var names = new HashMap<String, String>();
        identities
                .resolveActiveAccountIds(provider.get(), wrote.keySet(), teamId)
                .forEach((user, account) -> {
                    var member = standing.members().get(account);
                    if (member != null
                            && member.displayName() != null
                            && !standing.withheld().contains(account)
                            && account.toString().equals(wrote.get(user))) names.put(user, member.displayName());
                });
        return names;
    }
}
