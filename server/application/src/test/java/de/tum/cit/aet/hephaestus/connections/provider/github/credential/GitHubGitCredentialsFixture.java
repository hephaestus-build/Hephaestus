package de.tum.cit.aet.hephaestus.connections.provider.github.credential;

import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.connections.connection.SourceCredentials;
import de.tum.cit.aet.hephaestus.connections.provider.GitCredentialSource;
import de.tum.cit.aet.hephaestus.connections.provider.github.GitHubCalls;
import de.tum.cit.aet.hephaestus.connections.provider.github.GitHubInstallationTokens;

/** The credentials of GitHub over a test's own installation tokens. */
public final class GitHubGitCredentialsFixture {
    private GitHubGitCredentialsFixture() {}

    public static GitCredentialSource gitHubGitCredentials(
            SourceCredentials credentials, GitHubInstallationTokens appTokens) {
        return new GitHubGitCredentials(credentials, appTokens, mock(GitHubCalls.class));
    }
}
