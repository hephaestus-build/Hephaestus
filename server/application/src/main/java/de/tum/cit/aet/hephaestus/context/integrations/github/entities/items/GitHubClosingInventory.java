package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items;

import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.common.ScmGraphQlRead;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubRepositoryNameParser;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubSyncProperties;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.HashSet;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Asks GitHub whether it links exactly the issues that the record of a change closes. The stored rows cannot say so: a
 * webhook does not list the issues.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class GitHubClosingInventory {
    private final GitHubGraphQlClientProvider clients;
    private final GitHubSyncProperties properties;

    boolean confirms(GitHubActivity.Origin origin, GitHubActivity.Pull pull, GitHubActivity.ClosingCheck check) {
        var linked = pull.issues();
        if (TransactionSynchronizationManager.isActualTransactionActive()
                || check.token().connectionId() != origin.connectionId()
                || linked == null
                || !linked.listUnread()) return false;
        var repo = GitHubRepositoryNameParser.parse(origin.repository()).orElse(null);
        if (repo == null) return false;
        try {
            var client = clients.forConnection(origin.workspaceId(), check.token(), properties.graphqlTimeout());
            var response = ScmGraphQlRead.execute(client.documentName("GetPullRequestClosingInventory")
                    .variable("owner", repo.owner())
                    .variable("name", repo.name())
                    .variable("number", pull.ticket().number()));
            if (response == null || !response.isValid() || !response.getErrors().isEmpty()) return false;
            JsonNode data = JsonMapper.shared().valueToTree(response.getData());
            return matches(
                    data.path("repository").path("pullRequest"), origin.repository(), pull, linked.closing(), check);
        } catch (ConnectionEndedException | ProviderReply.ThrottleException stopped) {
            throw stopped;
        } catch (RuntimeException unavailable) {
            return false;
        }
    }

    /** An issue that this record may not name counts as one that it does not have. */
    static boolean matches(
            JsonNode pr,
            String repository,
            GitHubActivity.Pull pull,
            Set<Integer> closing,
            GitHubActivity.ClosingCheck check) {
        var links = pr.path("closingIssuesReferences");
        var page = links.path("pageInfo");
        if (!pr.path("number").isIntegralNumber()
                || pr.path("number").asLong(-1) != pull.ticket().number()
                || !check.url().equals(pr.path("url").asString(""))
                || !pull.head().equals(pr.path("headRefOid").asString(""))
                || !pull.base().equals(pr.path("baseRefOid").asString(""))
                || !links.path("totalCount").isIntegralNumber()
                || links.path("totalCount").asLong(-1) != closing.size()
                || !links.path("nodes").isArray()
                || links.path("nodes").size() != closing.size()
                || !page.path("hasNextPage").isBoolean()
                || page.path("hasNextPage").asBoolean(true)) return false;
        var listed = new HashSet<Integer>();
        for (var issue : links.path("nodes")) {
            if (!repository.equalsIgnoreCase(
                    issue.path("repository").path("nameWithOwner").asString(""))) return false;
            listed.add(issue.path("number").asInt(-1));
        }
        if (!listed.equals(closing)) return false;
        try {
            return check.updatedAt().equals(Instant.parse(pr.path("updatedAt").asString("")));
        } catch (DateTimeParseException invalid) {
            return false;
        }
    }
}
