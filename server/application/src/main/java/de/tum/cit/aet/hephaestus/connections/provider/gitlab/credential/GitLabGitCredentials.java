package de.tum.cit.aet.hephaestus.connections.provider.gitlab.credential;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.SourceAccess;
import de.tum.cit.aet.hephaestus.connections.connection.SourceCredentials;
import de.tum.cit.aet.hephaestus.connections.provider.GitAccess;
import de.tum.cit.aet.hephaestus.connections.provider.GitCredentialSource;
import lombok.RequiredArgsConstructor;
import org.eclipse.jgit.transport.UsernamePasswordCredentialsProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** Signs Git in at a GitLab server with the stored token. */
@Component
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true")
@RequiredArgsConstructor
class GitLabGitCredentials implements GitCredentialSource {
    private final SourceCredentials credentials;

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
                .withToken(workspaceId)
                .filter(read -> read.source().kind() == kind() && read.source().isAt(cloneUrl))
                .map(SourceAccess::bearer)
                .filter(bearer -> !bearer.token().isBlank())
                .<GitAccess>map(bearer -> {
                    var signIn = new UsernamePasswordCredentialsProvider("oauth2", bearer.token());
                    return new GitAccess.Granted(() -> signIn);
                })
                .orElseGet(GitAccess.None::new);
    }
}
