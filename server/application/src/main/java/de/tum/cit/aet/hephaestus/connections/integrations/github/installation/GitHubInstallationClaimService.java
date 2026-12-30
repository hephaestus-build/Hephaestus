package de.tum.cit.aet.hephaestus.connections.integrations.github.installation;

import de.tum.cit.aet.hephaestus.accounts.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectAttempt;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionCompletion;
import de.tum.cit.aet.hephaestus.connections.connection.StoredConnectionQuery;
import de.tum.cit.aet.hephaestus.connections.integrations.ConnectRefusedException;
import de.tum.cit.aet.hephaestus.connections.integrations.github.connection.GitHubAppUserAuthorizationClient;
import de.tum.cit.aet.hephaestus.connections.integrations.github.connection.GitHubAppUserAuthorizationClient.UserInstallation;
import de.tum.cit.aet.hephaestus.connections.integrations.github.connection.GitHubUserAuthorizationException;
import de.tum.cit.aet.hephaestus.connections.integrations.github.credential.GitHubAppTokenService;
import de.tum.cit.aet.hephaestus.platform.errors.AccessForbiddenException;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.contract.WorkspaceFacts;
import de.tum.cit.aet.hephaestus.workspaces.contract.Workspaces;
import de.tum.cit.aet.hephaestus.workspaces.spi.AccountWorkspaces;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceMemberships;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

/**
 * The person who set up an installation on GitHub returns with GitHub's one-time code. The code proves that their
 * GitHub account can access the installation, and that account must be the one linked to the signed-in Hephaestus
 * account. An admin can name their workspace, which then gets the connection. Without a name, the claim never creates or
 * reopens a workspace. It records an installation that needs an approval for an
 * instance admin, who adopts it through the instance-admin API with its sign-in assurance.
 */
@Service
@ConditionalOnServerRole
public class GitHubInstallationClaimService {

    private static final Logger log = LoggerFactory.getLogger(GitHubInstallationClaimService.class);

    private final GitHubAppUserAuthorizationClient userAuthorization;
    private final AccountIdentityQuery identities;
    private final GitProviderRegistry providers;
    private final GitHubInstallationReader github;
    private final GitHubInstallations gate;
    private final GitHubInstallationBinding binding;
    private final StoredConnectionQuery connections;
    private final Workspaces workspaces;
    private final WorkspaceMemberships memberships;
    private final AccountWorkspaces accountWorkspaces;
    private final WorkspaceSummaryQuery summaries;
    private final ConnectionCompletion completion;
    private final GitHubAppTokenService app;
    private final TransactionTemplate transactions;

    GitHubInstallationClaimService(
            GitHubAppUserAuthorizationClient userAuthorization,
            AccountIdentityQuery identities,
            GitProviderRegistry providers,
            GitHubInstallationReader github,
            GitHubInstallations gate,
            GitHubInstallationBinding binding,
            StoredConnectionQuery connections,
            Workspaces workspaces,
            WorkspaceMemberships memberships,
            AccountWorkspaces accountWorkspaces,
            WorkspaceSummaryQuery summaries,
            ConnectionCompletion completion,
            GitHubAppTokenService app,
            PlatformTransactionManager transactionManager) {
        this.userAuthorization = userAuthorization;
        this.identities = identities;
        this.providers = providers;
        this.github = github;
        this.gate = gate;
        this.binding = binding;
        this.connections = connections;
        this.workspaces = workspaces;
        this.memberships = memberships;
        this.accountWorkspaces = accountWorkspaces;
        this.summaries = summaries;
        this.completion = completion;
        this.app = app;
        this.transactions = new TransactionTemplate(transactionManager);
    }

    public GitHubInstallationClaimDTO claim(
            long installationId, String code, @Nullable String workspaceSlug, long callerAccountId) {
        if (!userAuthorization.isConfigured()) {
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "GitHub sign-in for the app is not set up on this instance. Ask your instance operator to set it up.");
        }
        // Before the code is used, so that a refusal leaves it for another try.
        ConnectAttempt attempt = workspaceSlug == null ? null : attempt(workspaceSlug, callerAccountId);
        UserInstallation.Account owned = null;
        long githubUserId;
        try {
            String userToken = userAuthorization.exchangeCode(code);
            UserInstallation accessible = userAuthorization
                    .findAccessibleInstallation(userToken, installationId)
                    .orElseThrow(() -> new ResponseStatusException(
                            HttpStatus.FORBIDDEN, "Your GitHub account cannot access this installation of the app."));
            if (attempt != null) {
                if (!accessible.ownedBy(userToken, userAuthorization)) {
                    throw new ResponseStatusException(
                            HttpStatus.FORBIDDEN, "Only an owner of the GitHub account can connect its installation.");
                }
                owned = accessible.account();
            }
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
        long providerId = providers
                .findProviderId("GITHUB", GitHubInstallations.GITHUB_SERVER_URL)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.SERVICE_UNAVAILABLE, "GitHub is not set up on this instance."));
        Optional<Long> linkedAccount = identities.resolveActiveAccountId(providerId, Long.toString(githubUserId), null);
        if (linkedAccount.isEmpty() || linkedAccount.get() != callerAccountId) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN, "Sign in to Hephaestus with the GitHub account that installed the app.");
        }

        GitHubInstallationReader.Installation live = github.read(installationId);
        if (attempt != null) {
            if (owned == null || owned.id() != live.accountId()) {
                throw new ResponseStatusException(
                        HttpStatus.FORBIDDEN,
                        "GitHub could not confirm your access to this installation. Install the app again.");
            }
            connect(attempt, live);
            return new GitHubInstallationClaimDTO(GitHubInstallationClaimDTO.Outcome.READY, workspaceSlug);
        }
        return Objects.requireNonNull(transactions.execute(status -> {
            gate.hold(installationId, live.accountId(), live.kind());
            Optional<WorkspaceFacts> workspace = connections
                    .findInstallationWorkspaceId(installationId)
                    .filter(id -> accountWorkspaces
                            .find(id)
                            .filter(state -> !state.purged())
                            .isPresent())
                    .flatMap(workspaces::find);
            if (workspace.isPresent()) {
                // Access to the installation is not membership: only a member or an instance admin learns where it is.
                var ready = workspace.get();
                boolean member =
                        memberships.activeRole(ready.id(), callerAccountId).isPresent();
                return new GitHubInstallationClaimDTO(
                        GitHubInstallationClaimDTO.Outcome.READY,
                        member || SecurityUtils.isSuperAdmin() ? ready.slug() : null);
            }
            var decided = gate.status(installationId);
            if (decided.filter(s -> s == GitHubInstallationStatus.ADOPTED).isPresent()) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "The workspace of this installation was deleted. Uninstall the app on GitHub, then install it again.");
            }
            String login = live.login();
            if (decided.filter(s -> s == GitHubInstallationStatus.DECLINED).isPresent()) {
                return new GitHubInstallationClaimDTO(GitHubInstallationClaimDTO.Outcome.DECLINED, null);
            }
            if (gate.belongsToDisconnectedWorkspace(live.accountId(), live.kind())) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "An admin disconnected GitHub from the workspace of this GitHub account. An admin of that workspace must connect GitHub again there.");
            }
            if (!gate.requiresApproval() && !accountWorkspaces.allows(login)) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT, "This instance does not sync the GitHub account " + login + ".");
            }
            var outcome = switch (binding.foresee(live.accountId(), login, live.kind())
                    .waitsFor()) {
                case CONNECTION -> GitHubInstallationClaimDTO.Outcome.SETTING_UP;
                case APPROVAL -> GitHubInstallationClaimDTO.Outcome.AWAITING_APPROVAL;
                case DELETION -> GitHubInstallationClaimDTO.Outcome.WAITING_FOR_DELETION;
            };
            if (outcome == GitHubInstallationClaimDTO.Outcome.SETTING_UP) {
                return new GitHubInstallationClaimDTO(outcome, null);
            }
            if (!gate.recordPending(installationId, live.accountId(), login, live.kind())) {
                throw GitHubInstallations.accountNotProcessed();
            }
            return new GitHubInstallationClaimDTO(outcome, null);
        }));
    }

    /** One answer for a workspace that does not exist and one that the caller does not administer. */
    private ConnectAttempt attempt(String workspaceSlug, long callerAccountId) {
        return summaries
                .findActiveIdBySlug(workspaceSlug)
                .filter(id ->
                        workspaces.find(id).filter(facts -> !facts.personal()).isPresent())
                .map(id -> begin(id, callerAccountId))
                .orElseThrow(GitHubInstallationClaimService::notAdmin);
    }

    private ConnectAttempt begin(long workspaceId, long callerAccountId) {
        try {
            return completion.begin(workspaceId, IntegrationKind.GITHUB, callerAccountId);
        } catch (AccessForbiddenException | EntityNotFoundException refused) {
            throw notAdmin();
        }
    }

    private static ResponseStatusException notAdmin() {
        return new ResponseStatusException(
                HttpStatus.FORBIDDEN, "You can connect GitHub only to a workspace that you administer.");
    }

    /** The completion holds the workspace and asks for the role again. */
    private void connect(ConnectAttempt attempt, GitHubInstallationReader.Installation live) {
        try {
            completion.completeFirstConnection(attempt, new VerifiedInstallation(live.data()).completed(app.appId()));
        } catch (ConnectRefusedException | ConnectionCompletion.InstanceConnectedElsewhereException refused) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, refused.getMessage(), refused);
        } catch (IllegalStateException changed) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "The workspace changed while you connected GitHub. Try again.", changed);
        }
    }
}
