package de.tum.cit.aet.hephaestus.connections.provider.github.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.StoredConnectionQuery;
import de.tum.cit.aet.hephaestus.connections.connection.oauth.OAuthStates;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectFailure;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionTarget;
import de.tum.cit.aet.hephaestus.connections.provider.DisconnectEffects.ProviderStep;
import de.tum.cit.aet.hephaestus.connections.provider.RedirectConnectionStrategy;
import de.tum.cit.aet.hephaestus.connections.provider.SignedState;
import de.tum.cit.aet.hephaestus.connections.provider.TokenCheck.Question;
import de.tum.cit.aet.hephaestus.connections.provider.github.client.GitHubProperties;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubAppUserAuthorizationClient.UserInstallation;
import de.tum.cit.aet.hephaestus.connections.provider.github.installation.GitHubInstallationBinding;
import de.tum.cit.aet.hephaestus.connections.provider.github.installation.GitHubInstallationReader;
import de.tum.cit.aet.hephaestus.connections.provider.github.installation.VerifiedInstallation;
import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceProviderAccounts;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceRoots;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/**
 * Connects a workspace to a GitHub App installation, or again to its account with a token.
 *
 * <p>The {@code installation_id} GitHub appends to the callback can be forged, so it is only a claim: the App requests
 * user authorization during installation, and the connect proves the claim with the returned {@code code} — the
 * installation must be one the authorizing person can access, on an account they own. The signed state proves which
 * workspace and administrator started the flow; this proves the installation.
 *
 * @see <a href="https://docs.github.com/en/apps/creating-github-apps/registering-a-github-app/about-the-setup-url">GitHub: the installation_id can be spoofed</a>
 */
@ConditionalOnServerRole
@Component
public class GitHubConnectionStrategy implements RedirectConnectionStrategy {

    private static final Logger log = LoggerFactory.getLogger(GitHubConnectionStrategy.class);

    private static final String CALLBACK_PARAM_CODE = "code";
    private static final String CALLBACK_PARAM_INSTALLATION_ID = "installation_id";
    private static final String CALLBACK_PARAM_SETUP_ACTION = "setup_action";
    private static final String CALLBACK_PARAM_STATE = "state";
    private static final String SETUP_ACTION_REQUEST = "request";
    private static final String SETUP_ACTION_INSTALL = "install";

    private final GitHubProperties.App app;
    private final OAuthStates oauthStates;
    private final GitHubAppUserAuthorizationClient userAuthorization;
    private final GitHubInstallationReader installations;
    private final GitHubInstallationBinding binding;
    private final StoredConnectionQuery connections;
    private final WorkspaceProviderAccounts accounts;
    private final WorkspaceRoots workspaces;

    public GitHubConnectionStrategy(
            GitHubProperties gitHubProperties,
            OAuthStates oauthStates,
            GitHubAppUserAuthorizationClient userAuthorization,
            GitHubInstallationReader installations,
            GitHubInstallationBinding binding,
            StoredConnectionQuery connections,
            WorkspaceProviderAccounts accounts,
            WorkspaceRoots workspaces) {
        this.app = gitHubProperties.app();
        this.oauthStates = oauthStates;
        this.userAuthorization = userAuthorization;
        this.installations = installations;
        this.binding = binding;
        this.connections = connections;
        this.accounts = accounts;
        this.workspaces = workspaces;
    }

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITHUB;
    }

    /** An installation needs the app of this instance. A token needs nothing from it. */
    @Override
    public boolean reconnectsSource(boolean appInstallation) {
        return !appInstallation
                || (app.id() > 0
                        && app.installationUrl() != null
                        && app.hasSigningKey()
                        && userAuthorization.isConfigured());
    }

    @Override
    public ConnectInitiation initiate(InitiateRequest request) {
        String token = request.token();
        return token == null ? install(request) : reconnect(request.workspaceId(), token);
    }

    /** GitHub gives a token connection no ID of its own, so GitHub must know the account that the workspace follows. */
    private ConnectInitiation.CheckDisconnected reconnect(long workspaceId, String token) {
        var account = accounts.providerAccount(workspaceId).orElseThrow();
        var disconnected = connections.findAll(workspaceId, IntegrationKind.GITHUB).stream()
                .filter(row -> !row.active() && row.config() instanceof GitHubPatConfig)
                .map(row -> new ConnectInitiation.Disconnected(
                        row.id(),
                        new Question(
                                Objects.requireNonNull(row.config().configuredUrl()),
                                token,
                                row.config().tokenAccountId(),
                                account.accountLogin(),
                                List.of(),
                                Set.of())))
                .toList();
        if (disconnected.isEmpty()) {
            throw new InvalidInputException(
                    "This workspace has no disconnected GitHub connection that used a token. Install the GitHub App to connect it.");
        }
        return new ConnectInitiation.CheckDisconnected(disconnected);
    }

    /** The account can have another login since the disconnect, and sync asks GitHub for it by its login. */
    @Override
    public void reconnected(long workspaceId, String account) {
        workspaces.renameAccount(workspaceId, account);
    }

    private ConnectInitiation.RedirectToVendor install(InitiateRequest request) {
        String installationUrl = app.installationUrl();
        if (app.id() <= 0 || installationUrl == null || !app.hasSigningKey()) {
            throw new InvalidInputException(
                    "We could not start the GitHub App installation because it is not set up on this instance. Ask your instance operator to set it up.");
        }
        if (!userAuthorization.isConfigured()) {
            throw new InvalidInputException(
                    "We could not verify the GitHub App installation because its sign-in is not set up on this instance. Ask your instance operator to set it up.");
        }
        SignedState state = oauthStates.issue(request.workspaceId(), IntegrationKind.GITHUB, request.actorAccountId());
        String separator = installationUrl.contains("?") ? "&" : "?";
        URI vendorUrl = URI.create(installationUrl
                + separator
                + CALLBACK_PARAM_STATE
                + "="
                + URLEncoder.encode(state.value(), StandardCharsets.UTF_8));
        return new ConnectInitiation.RedirectToVendor(vendorUrl, state);
    }

    /**
     * With user authorization during installation, GitHub sends every installer here, including one who installed
     * from GitHub or from the workspace wizard. A new installation goes to its setup page, which proves the
     * installer with the one-time code; an update or a request for an owner's approval goes home.
     */
    @Override
    public Optional<String> providerInitiatedLanding(Map<String, String> callbackParams) {
        if (!callbackParams.containsKey(CALLBACK_PARAM_SETUP_ACTION)) {
            return Optional.empty();
        }
        Optional<Long> installationId = parseInstallationId(callbackParams.get(CALLBACK_PARAM_INSTALLATION_ID));
        String code = callbackParams.get(CALLBACK_PARAM_CODE);
        if (!SETUP_ACTION_INSTALL.equals(callbackParams.get(CALLBACK_PARAM_SETUP_ACTION))
                || installationId.isEmpty()
                || code == null
                || code.isBlank()) {
            return Optional.of("/");
        }
        return Optional.of("/github/installations/" + installationId.get() + "/setup?code="
                + URLEncoder.encode(code, StandardCharsets.UTF_8));
    }

    @Override
    public ConnectFinalization finalizeConnect(ConnectionTarget target, Map<String, String> callbackParams) {
        if (SETUP_ACTION_REQUEST.equals(callbackParams.get(CALLBACK_PARAM_SETUP_ACTION))) {
            return new ConnectFinalization.Failed(
                    ConnectFailure.OWNER_APPROVAL_NEEDED,
                    "An owner of the GitHub account must approve the installation request. When the owner approves it, connect GitHub again.");
        }
        Optional<Long> installationId = parseInstallationId(callbackParams.get(CALLBACK_PARAM_INSTALLATION_ID));
        if (installationId.isEmpty()) {
            return new ConnectFinalization.Failed("GitHub did not name the installation to connect.");
        }
        String code = callbackParams.get(CALLBACK_PARAM_CODE);
        if (code == null || code.isBlank()) {
            return new ConnectFinalization.Failed(
                    ConnectFailure.AUTHORIZATION_MISSING,
                    "GitHub did not confirm who installed the app, so Hephaestus cannot connect the installation. The GitHub App must request user authorization during installation.");
        }
        try {
            return verify(target, installationId.get(), code);
        } catch (GitHubUserAuthorizationException e) {
            log.warn(
                    "GitHub installation verification failed: workspaceId={}, installationId={}, error={}",
                    target.workspaceId(),
                    installationId.get(),
                    e.getClass().getSimpleName());
            return notConfirmed();
        }
    }

    @Override
    public <T> T complete(long workspaceId, ConnectFinalization.Completed verified, Supplier<T> connection) {
        return binding.connect(
                (VerifiedInstallation) Objects.requireNonNull(verified.evidence()), workspaceId, connection);
    }

    @Override
    public String instanceNoun() {
        return "GitHub App installation";
    }

    @Override
    public Optional<String> claimedInstance(Map<String, String> callbackParams) {
        return Optional.ofNullable(callbackParams.get(CALLBACK_PARAM_INSTALLATION_ID));
    }

    /** The verified installation replaces the whole configuration, because a workspace sets nothing in it. */
    @Override
    public ConnectionConfig reauthorized(ConnectionConfig current, ConnectionConfig verified) {
        return verified;
    }

    private ConnectFinalization verify(ConnectionTarget target, long installationId, String code) {
        String userToken = userAuthorization.exchangeCode(code);
        Optional<UserInstallation> installation =
                userAuthorization.findAccessibleInstallation(userToken, installationId);
        if (installation.isEmpty()) {
            log.warn(
                    "Rejected GitHub installation the authorizing user cannot access: workspaceId={}, installationId={}",
                    target.workspaceId(),
                    installationId);
            return new ConnectFinalization.Failed(
                    ConnectFailure.NO_ACCESS, "Your GitHub account cannot access this installation of the app.");
        }
        UserInstallation.Account account = installation.get().account();
        String login = account == null ? null : account.login();
        if (account == null
                || login == null
                || !owns(userToken, installation.get().targetType(), account.id(), login)) {
            log.warn(
                    "Rejected GitHub installation the authorizing user does not own: workspaceId={}, installationId={}",
                    target.workspaceId(),
                    installationId);
            return new ConnectFinalization.Failed(
                    ConnectFailure.NOT_OWNER,
                    "Only an owner of the GitHub account "
                            + (login == null ? "" : login + " ")
                            + "can connect its installation.");
        }
        // The person's token proves the ownership. What the installation is comes from the app's own read.
        GitHubInstallationReader.Installation live;
        try {
            live = installations.read(installationId);
        } catch (ResponseStatusException refused) {
            String reason = Objects.requireNonNull(refused.getReason());
            return refused.getStatusCode().is5xxServerError()
                    ? new ConnectFinalization.Failed(reason)
                    : new ConnectFinalization.Failed(ConnectFailure.INSTALLATION_UNUSABLE, reason);
        }
        if (live.accountId() != account.id()) return notConfirmed();
        return new VerifiedInstallation(live.data(), live.repositorySelection()).completed(app.id());
    }

    private static ConnectFinalization notConfirmed() {
        return new ConnectFinalization.Failed(
                ConnectFailure.NOT_CONFIRMED,
                "GitHub could not confirm your access to this installation. Connect GitHub again.");
    }

    /**
     * Binding an installation hands the workspace every repository it covers, which can be more than the authorizing
     * person may read, so seeing the installation is not enough: they must own the account it is installed on.
     */
    private boolean owns(String userToken, @Nullable String targetType, long accountId, String login) {
        return switch (targetType) {
            case "Organization" -> userAuthorization.ownsOrganization(userToken, login);
            case "User" -> userAuthorization.userId(userToken) == accountId;
            case null, default -> false;
        };
    }

    private static Optional<Long> parseInstallationId(@Nullable String raw) {
        if (raw == null || raw.isBlank()) {
            return Optional.empty();
        }
        try {
            return Optional.of(Long.parseLong(raw.trim())).filter(id -> id > 0);
        } catch (NumberFormatException e) {
            return Optional.empty();
        }
    }

    /** {@link GitHubResourceAdapter} removes an installation. Nothing removes a token that a person issued. */
    @Override
    public Set<ProviderStep> stepsAfterDisconnect(boolean appInstallation) {
        return appInstallation ? Set.of() : Set.of(ProviderStep.REVOKE_ACCESS_TOKEN);
    }
}
