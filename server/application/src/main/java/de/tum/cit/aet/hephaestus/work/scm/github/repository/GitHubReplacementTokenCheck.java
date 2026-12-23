package de.tum.cit.aet.hephaestus.work.scm.github.repository;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderReply;
import de.tum.cit.aet.hephaestus.connections.provider.ReplacementCredentialCheck;
import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.exception.RepositoryNotFoundOnGitProviderException;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubRepositoryNameParser;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubRepositoryNameParser.RepositoryOwnerAndName;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubSyncProperties;
import de.tum.cit.aet.hephaestus.workspaces.spi.RepositoryMonitorQuery;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.IntStream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/**
 * A new token must belong to an account that GitHub names, and must read at least one repository that the workspace
 * monitors. One is enough: a repository that was deleted or made private to others would otherwise block every
 * replacement, and sync reports each repository that it cannot read.
 *
 * <p>The requests do not use the circuit breaker. The stored token may have opened it, and a replacement is the way out
 * of that. A permit whose result nobody reports would block sync.
 */
@Component
@RequiredArgsConstructor
public class GitHubReplacementTokenCheck implements ReplacementCredentialCheck {
    /** Repositories in one request. GitHub limits the nodes of a query, and a workspace can monitor hundreds. */
    static final int BATCH = 50;

    /** GitHub's errors for a repository that this token may not read. Any other error leaves the repository unanswered. */
    private static final Set<String> NOT_READABLE = Set.of("NOT_FOUND", "FORBIDDEN");

    private final GitHubGraphQlClientProvider clients;
    private final GitHubSyncProperties syncProperties;
    private final RepositoryMonitorQuery monitors;
    private final GitHubRepositorySyncService repositorySync;

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITHUB;
    }

    @Override
    public void requireAccess(
            WorkspaceConnectionRef connection, @Nullable String serverUrl, @Nullable Long groupId, String token) {
        if (ScmOrigin.of(serverUrl)
                .filter(GitHubRepositoryIdentityLookup.CLIENT_ORIGIN::equals)
                .isEmpty()) {
            // The client asks github.com only, and a token for another server must not go there.
            throw refused(
                    "This workspace uses a GitHub server other than github.com. Hephaestus cannot check a token for it.",
                    null);
        }
        List<Monitored> monitored = monitors.available(connection.workspaceId()).stream()
                .flatMap(repository -> GitHubRepositoryNameParser.parse(repository.nameWithOwner()).stream()
                        .map(name -> new Monitored(name, repository.nativeId())))
                .toList();
        if (monitored.isEmpty()) {
            read(token, List.of());
            return;
        }
        boolean unanswered = false;
        List<Monitored> moved = new ArrayList<>();
        for (int from = 0; from < monitored.size(); from += BATCH) {
            var batch = monitored.subList(from, Math.min(from + BATCH, monitored.size()));
            var response = read(token, batch);
            Map<String, Object> answer = Objects.requireNonNull(response.getData());
            for (int index = 0; index < batch.size(); index++) {
                if (!(answer.get("r" + index) instanceof Map<?, ?> found)) continue;
                if (found.get("databaseId") instanceof Number id
                        && id.longValue() == batch.get(index).nativeId()) return;
                moved.add(batch.get(index));
            }
            unanswered |= IntStream.range(0, response.getErrors().size())
                    .mapToObj(index -> String.valueOf(ProviderReply.errorType(response, index)))
                    .anyMatch(type -> !NOT_READABLE.contains(type));
        }
        // GitHub follows the old name of a moved repository until another repository takes that name.
        for (Monitored repository : moved) {
            try {
                repositorySync.resolveRepositoryNameById(token, repository.nativeId());
                return;
            } catch (RepositoryNotFoundOnGitProviderException unreadable) {
                // The token cannot read this one, and the next one decides.
            } catch (RuntimeException failure) {
                throw unavailable(failure);
            }
        }
        if (unanswered) throw unavailable(null);
        throw refused(
                "This token reads none of the repositories of this workspace. Give it access to them."
                        + " If the organization uses single sign-on, authorize the token for the organization on GitHub.",
                null);
    }

    /** GitHub's answer, which names the token's account and each repository that the token reads. */
    private ClientGraphQlResponse read(String token, List<Monitored> repositories) {
        Map<String, @Nullable Object> variables = new HashMap<>();
        for (int index = 0; index < repositories.size(); index++) {
            variables.put("owner" + index, repositories.get(index).name().owner());
            variables.put("name" + index, repositories.get(index).name().name());
        }
        ClientGraphQlResponse response;
        try {
            response = clients.withToken(token)
                    .document(document(repositories.size()))
                    .variables(variables)
                    .execute()
                    .block(syncProperties.graphqlTimeout());
        } catch (RuntimeException failure) {
            throw problemOf(failure);
        }
        if (response == null) throw unavailable(null);
        Map<String, Object> answer = response.getData();
        // GitHub answers a repository that the token cannot read with an error beside the account, so errors alone
        // decide nothing here.
        if (answer == null || answer.get("viewer") == null) throw unavailable(null);
        return response;
    }

    private static ResponseStatusException problemOf(RuntimeException failure) {
        var refusal = ProviderReply.refusalOf(failure);
        if (refusal == null) return unavailable(failure);
        return switch (ProviderReply.classify(ProviderReply.signalOf(refusal), Instant.now())) {
            case ProviderReply.AuthLost _ ->
                refused(
                        "GitHub does not accept this token. Check that you copied all of it and that it has not"
                                + " expired.",
                        failure);
            case ProviderReply.Forbidden _ ->
                refused(
                        "GitHub does not let this token read the repositories of this workspace. Check the"
                                + " permissions of the token. If the organization uses single sign-on, authorize"
                                + " the token for it on GitHub. Then try again in a few minutes.",
                        failure);
            default -> unavailable(failure);
        };
    }

    private record Monitored(RepositoryOwnerAndName name, long nativeId) {}

    private static String document(int repositories) {
        var variables = new StringBuilder();
        var fields = new StringBuilder("viewer{databaseId}");
        for (int index = 0; index < repositories; index++) {
            variables.append(index == 0 ? "(" : ",").append("$owner%1$d:String!,$name%1$d:String!".formatted(index));
            fields.append(" r%1$d:repository(owner:$owner%1$d,name:$name%1$d){databaseId}".formatted(index));
        }
        return "query CheckReplacementToken" + variables + (repositories == 0 ? "" : ")") + "{" + fields + "}";
    }

    private static ResponseStatusException refused(String reason, @Nullable RuntimeException cause) {
        return new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT, reason, cause);
    }

    private static ResponseStatusException unavailable(@Nullable RuntimeException cause) {
        return new ResponseStatusException(
                HttpStatus.BAD_GATEWAY,
                "GitHub did not confirm this token, so Hephaestus kept the stored one. Try again in a moment.",
                cause);
    }
}
