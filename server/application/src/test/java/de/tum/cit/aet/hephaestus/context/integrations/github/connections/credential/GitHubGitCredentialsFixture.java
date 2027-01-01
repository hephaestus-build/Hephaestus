package de.tum.cit.aet.hephaestus.context.integrations.github.connections.credential;

import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.context.connections.connection.StoredCredentials;
import de.tum.cit.aet.hephaestus.context.integrations.git.connections.GitCredentialSource;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubCalls;

/** The credentials of GitHub over a test's own installation tokens. */
public final class GitHubGitCredentialsFixture {
    private GitHubGitCredentialsFixture() {}

    public static GitCredentialSource gitHubGitCredentials(
            StoredCredentials credentials, GitHubAppTokenService appTokens) {
        return new GitHubGitCredentials(credentials, appTokens, mock(GitHubCalls.class));
    }
}
