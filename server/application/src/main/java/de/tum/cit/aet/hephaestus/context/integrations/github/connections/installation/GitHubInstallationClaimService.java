package de.tum.cit.aet.hephaestus.context.integrations.github.connections.installation;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectAttempt;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubAppUserAuthorizationClient;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubAppUserAuthorizationClient.UserInstallation;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubUserAuthorizationException;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonSourceNamespace;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/** Connects an installation only after the workspace admin proves ownership with their linked GitHub account. */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class GitHubInstallationClaimService {

    private static final Logger log = LoggerFactory.getLogger(GitHubInstallationClaimService.class);

    private final GitHubAppUserAuthorizationClient userAuthorization;
    private final AccountIdentityQuery identities;
    private final GitProviderRegistry providers;
    private final GitHubInstallationReader github;
    private final GitHubInstallationConnect existing;

    public GitHubInstallationClaimDTO claim(
            long installationId, String code, String workspaceSlug, long callerAccountId) {
        if (!userAuthorization.isConfigured()) {
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "GitHub sign-in for the app is not set up on this instance. Ask your instance operator to set it up.");
        }
        // Before the code is used, so that a refusal leaves it for another try.
        ConnectAttempt attempt = existing.begin(workspaceSlug, callerAccountId);
        UserInstallation.Account owned;
        long githubUserId;
        try {
            String userToken = userAuthorization.exchangeCode(code);
            UserInstallation accessible = userAuthorization
                    .findAccessibleInstallation(userToken, installationId)
                    .orElseThrow(() -> new ResponseStatusException(
                            HttpStatus.FORBIDDEN, "Your GitHub account cannot access this installation of the app."));
            if (!accessible.ownedBy(userToken, userAuthorization)) {
                throw new ResponseStatusException(
                        HttpStatus.FORBIDDEN, "Only an owner of the GitHub account can connect its installation.");
            }
            owned = accessible.account();
            githubUserId = userAuthorization.userId(userToken);
        } catch (GitHubUserAuthorizationException e) {
            log.warn(
                    "GitHub installation claim not verified: installationId={}, error={}",
                    installationId,
                    e.getClass().getSimpleName());
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "GitHub could not confirm your access to this installation. Install the app again.",
                    e);
        }
        long serverId = providers
                .findServerId("GITHUB", PersonSourceNamespace.GITHUB_DEFAULT_URL)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.SERVICE_UNAVAILABLE, "GitHub is not set up on this instance."));
        Optional<Long> linkedAccount = identities.resolveActiveAccountId(serverId, Long.toString(githubUserId), null);
        if (linkedAccount.isEmpty() || linkedAccount.get() != callerAccountId) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN, "Sign in to Hephaestus with the GitHub account that installed the app.");
        }

        GitHubInstallationReader.Installation live = github.read(installationId);
        if (owned == null || owned.id() != live.accountId()) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "GitHub could not confirm your access to this installation. Install the app again.");
        }
        existing.connect(attempt, live);
        return new GitHubInstallationClaimDTO(workspaceSlug);
    }
}
