package de.tum.cit.aet.hephaestus.connections.provider.gitlab.credential;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.StoredCredentials;
import de.tum.cit.aet.hephaestus.connections.connection.StoredCredentials.StoredCredential;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.connections.provider.GitAccess;
import de.tum.cit.aet.hephaestus.connections.provider.GitCredential;
import de.tum.cit.aet.hephaestus.connections.provider.GitCredentialSource;
import de.tum.cit.aet.hephaestus.connections.provider.calls.GitTokenCredential;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.GitLabCalls;
import java.time.Duration;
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
    public GitAccess find(long workspaceId, String cloneUrl) {
        return credentials
                .find(workspaceId, kind(), ConnectionPurpose.WORK)
                .filter(stored -> stored.connection()
                        .config()
                        .sourceAccess()
                        .filter(source -> source.isAt(cloneUrl))
                        .isPresent())
                .map(StoredCredential::token)
                .filter(bearer -> !bearer.token().isBlank())
                .<GitAccess>map(bearer -> new GitAccess.Granted(signIn(workspaceId, cloneUrl, bearer.token())))
                .orElseGet(GitAccess.None::new);
    }

    private GitCredential signIn(long workspaceId, String cloneUrl, String token) {
        return new GitTokenCredential(
                token,
                cloneUrl,
                path -> gitlab.ofWorkspace(workspaceId).read(API_READ, Void.class, "/projects/{path}", path),
                this,
                workspaceId);
    }
}
