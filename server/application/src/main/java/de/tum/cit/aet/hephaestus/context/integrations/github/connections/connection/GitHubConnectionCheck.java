package de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.StoredCredentials;
import de.tum.cit.aet.hephaestus.context.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionCheck;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionCheckDTO;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.context.connections.integrations.TokenCheck.Answer.Unanswered;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.InstallationNotFoundException;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.client.GitHubClient;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.credential.GitHubAppTokenService;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;

/**
 * For the App, GitHub names what its installation grants. A classic token names its scopes. A fine-grained token names
 * nothing about itself, so the answer leaves its permissions open.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class GitHubConnectionCheck implements ConnectionCheck {
    /** What the App needs. {@code docs/admin/github-app-permissions.mdx} says why, and a test compares the two. */
    static final Map<String, String> REQUIRED = Map.of(
            "metadata", "read",
            "contents", "read",
            "pull_requests", "write",
            "issues", "write",
            "members", "read",
            "issue_types", "read",
            "checks", "read",
            "statuses", "read",
            "discussions", "read",
            "organization_projects", "read");

    /**
     * Each scope that a classic token needs, with the scopes that give it. GitHub
     * <a href="https://docs.github.com/en/issues/planning-and-tracking-with-projects/automating-your-project/using-the-api-to-manage-projects#authentication">names
     * read:project or project</a> for queries of Projects.
     */
    private static final Map<String, Set<String>> CLASSIC_SCOPES = Map.of(
            "repo", Set.of("repo"),
            "read:org", Set.of("read:org", "write:org", "admin:org"),
            "read:project", Set.of("read:project", "project"));

    private static final Duration LIMIT = Duration.ofSeconds(20);

    private final StoredCredentials credentials;
    private final GitHubAppTokenService app;
    private final GitHubClient github;

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITHUB;
    }

    @Override
    public Answer check(long workspaceId, long connectionId) {
        var config = credentials
                .find(workspaceId, connectionId, kind(), ConnectionPurpose.WORK)
                .orElseThrow(() -> new EntityNotFoundException("GitHub connection", connectionId))
                .connection()
                .config();
        try {
            if (config instanceof GitHubAppConfig installed && installed.installationId() != null)
                return new Answer.Known(installation(installed.installationId()));
            return new Answer.Known(token(github.ofWorkspace(workspaceId, connectionId, ConnectionPurpose.WORK)
                    .read(LIMIT, Account.class, "/user")));
        } catch (InstallationNotFoundException _) {
            return new Answer.Known(ConnectionCheckDTO.refused());
        } catch (RuntimeException failure) {
            return switch (GitHubTokenCheck.replyTo(failure)) {
                case ProviderReply.AuthLost _ -> new Answer.Known(ConnectionCheckDTO.refused());
                case ProviderReply.Throttled limited ->
                    new Answer.Unknown(new Unanswered("GitHub limits requests and did not answer", limited));
                default -> new Answer.Unknown(new Unanswered("GitHub did not answer about this connection"));
            };
        }
    }

    private ConnectionCheckDTO installation(long id) {
        var grants = app.grants(id);
        if (grants.suspendedAt() != null) return ConnectionCheckDTO.refused();
        var granted = grants.permissions();
        if (granted == null) return ConnectionCheckDTO.undescribed();
        var missing = REQUIRED.entrySet().stream()
                .filter(needed -> !grants(granted.get(needed.getKey()), needed.getValue()))
                .map(needed -> needed.getKey() + ": " + needed.getValue())
                .sorted()
                .toList();
        return ConnectionCheckDTO.permitted(
                missing, grants(granted.get("issues"), "write") && grants(granted.get("pull_requests"), "write"));
    }

    private static boolean grants(@Nullable String level, String needed) {
        return level != null && (level.equals(needed) || level.equals("write") || level.equals("admin"));
    }

    private static ConnectionCheckDTO token(ResponseEntity<Account> answer) {
        List<String> header = answer.getHeaders().get("X-OAuth-Scopes");
        if (header == null) return ConnectionCheckDTO.undescribed();
        var scopes = header.stream()
                .flatMap(value -> Arrays.stream(value.split(",")))
                .map(String::strip)
                .collect(Collectors.toSet());
        var missing = CLASSIC_SCOPES.entrySet().stream()
                .filter(scope -> scope.getValue().stream().noneMatch(scopes::contains))
                .map(Map.Entry::getKey)
                .sorted()
                .toList();
        return ConnectionCheckDTO.permitted(missing, scopes.contains("repo"));
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record Account(long id) {}
}
