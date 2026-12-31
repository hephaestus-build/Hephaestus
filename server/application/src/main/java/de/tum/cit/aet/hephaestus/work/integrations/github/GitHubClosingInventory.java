package de.tum.cit.aet.hephaestus.work.integrations.github;

import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubRepositoryNameParser;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubSyncProperties;
import de.tum.cit.aet.hephaestus.work.scm.common.ScmGraphQlRead;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** An empty mirror cannot establish that GitHub has no visible closing issues. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class GitHubClosingInventory {
    private final GitHubGraphQlClientProvider clients;
    private final GitHubSyncProperties properties;

    boolean empty(GitHubActivity.Origin origin, GitHubActivity.Pull pull, GitHubActivity.ClosingCheck check) {
        if (TransactionSynchronizationManager.isActualTransactionActive()
                || check.token().connectionId() != origin.connectionId()
                || pull.issues() == null
                || !pull.issues().namesNothing()) return false;
        var repo = GitHubRepositoryNameParser.parse(origin.repository()).orElse(null);
        if (repo == null) return false;
        try {
            var client = clients.forConnection(origin.workspaceId(), check.token(), properties.graphqlTimeout());
            var response = ScmGraphQlRead.execute(client.documentName("GetPullRequestClosingInventory")
                    .variable("owner", repo.owner())
                    .variable("name", repo.name())
                    .variable("number", pull.ticket().number()));
            if (response == null || !response.isValid() || !response.getErrors().isEmpty()) return false;
            // The HTTP mapper omits nulls. Here a returned null cursor and a missing cursor mean different things.
            JsonNode data = JsonMapper.shared().valueToTree(response.getData());
            return matches(data.path("repository").path("pullRequest"), pull, check);
        } catch (ConnectionEndedException | ProviderReply.ThrottleException stopped) {
            throw stopped;
        } catch (RuntimeException unavailable) {
            return false;
        }
    }

    static boolean matches(JsonNode pr, GitHubActivity.Pull pull, GitHubActivity.ClosingCheck check) {
        var links = pr.path("closingIssuesReferences");
        var page = links.path("pageInfo");
        if (!pr.path("number").isIntegralNumber()
                || pr.path("number").asLong(-1) != pull.ticket().number()
                || !check.url().equals(pr.path("url").asString(""))
                || !pull.head().equals(pr.path("headRefOid").asString(""))
                || !pull.base().equals(pr.path("baseRefOid").asString(""))
                || !links.path("totalCount").isIntegralNumber()
                || links.path("totalCount").asLong(-1) != 0
                || !links.path("nodes").isArray()
                || !links.path("nodes").isEmpty()
                || !page.path("hasNextPage").isBoolean()
                || page.path("hasNextPage").asBoolean(true)
                || !page.path("endCursor").isNull()) return false;
        try {
            return check.updatedAt().equals(Instant.parse(pr.path("updatedAt").asString("")));
        } catch (DateTimeParseException invalid) {
            return false;
        }
    }
}
