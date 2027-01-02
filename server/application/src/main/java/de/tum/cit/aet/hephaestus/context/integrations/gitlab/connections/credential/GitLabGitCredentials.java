package de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.credential;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.context.connections.connection.StoredCredentials;
import de.tum.cit.aet.hephaestus.context.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.context.integrations.git.connections.GitAccess;
import de.tum.cit.aet.hephaestus.context.integrations.git.connections.GitCredential;
import de.tum.cit.aet.hephaestus.context.integrations.git.connections.GitCredentialSource;
import de.tum.cit.aet.hephaestus.context.integrations.git.connections.client.GitTokenCredential;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabCalls;
import java.time.Duration;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** Signs Git in at a GitLab server with the stored token. */
@Component
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true")
@RequiredArgsConstructor
class GitLabGitCredentials implements GitCredentialSource {
    private static final Duration API_READ = Duration.ofSeconds(15);

    private final StoredCredentials credentials;
    private final GitLabCalls gitlab;

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITLAB;
    }

    @Override
    public String reviewHead(long number) {
        return "refs/merge-requests/" + number + "/head";
    }

    @Override
    public GitAccess find(long workspaceId, long connectionId, String cloneUrl) {
        return credentials
                .find(workspaceId, connectionId, kind(), ConnectionPurpose.WORK)
                .filter(stored -> stored.connection()
                        .config()
                        .sourceAccess()
                        .filter(source -> source.allowsClone(cloneUrl))
                        .isPresent())
                .flatMap(stored -> Optional.ofNullable(stored.token())
                        .filter(bearer -> !bearer.token().isBlank())
                        .<GitAccess>map(bearer -> new GitAccess.Granted(
                                signIn(workspaceId, stored.connection().fencingToken(), cloneUrl, bearer.token()))))
                .orElseGet(GitAccess.None::new);
    }

    private GitCredential signIn(long workspaceId, ConnectionFencingToken grant, String cloneUrl, String token) {
        return new GitTokenCredential(
                token,
                cloneUrl,
                path -> gitlab.ofWorkspace(workspaceId, grant).read(API_READ, Void.class, "/projects/{path}", path),
                () -> find(workspaceId, grant.connectionId(), cloneUrl),
                _ -> {});
    }
}
