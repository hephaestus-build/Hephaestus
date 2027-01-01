package de.tum.cit.aet.hephaestus.context.integrations.slack.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identities.apps.WorkspaceApps;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.oauth.OAuthStates;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectFailure;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionTarget;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.DisconnectEffects.ProviderStep;
import de.tum.cit.aet.hephaestus.context.connections.integrations.InstanceWebhooks;
import de.tum.cit.aet.hephaestus.context.connections.integrations.RedirectConnectionStrategy;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SignedState;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackConfig;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.connection.SlackOAuthClient.OAuthV2Access;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.PublicApiUrls;
import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.platform.web.errors.PublicAddressNotConfirmedException;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** Slack OAuth strategy. A rotating installation is rejected rather than stored: no refresh path exists,
 *  so accepting one would leave a connection that stops working at the first rotation. */
@ConditionalOnServerRole
@Component
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true", matchIfMissing = false)
public class SlackConnectionStrategy implements RedirectConnectionStrategy {

    private static final Logger log = LoggerFactory.getLogger(SlackConnectionStrategy.class);

    // Slack says no with these. Its other errors are faults, and another attempt can pass.
    private static final Set<String> REFUSED_EXCHANGES = Set.of(
            "invalid_code",
            "invalid_client_id",
            "bad_client_secret",
            "bad_redirect_uri",
            "access_denied",
            "invalid_client",
            "invalid_grant",
            "invalid_scope",
            "scope_not_allowed");

    private static final String AUTHORIZE_URL = "https://slack.com/oauth/v2/authorize";

    // Exact Slack bot scopes used by current code and subscribed events. Channel reading still requires
    // workspace-admin channel activation and the per-member opt-out firewall.
    static final Set<String> DEFAULT_SCOPES = Set.of(
            "chat:write",
            "reactions:read",
            "reactions:write",
            "files:read",
            "im:write",
            "im:history",
            "channels:history",
            "groups:history",
            "channels:read",
            "channels:join",
            "groups:read",
            "users:read");

    private final OAuthStates oauthStates;
    private final SlackOAuthClient oauthClient;
    private final InstanceWebhooks providerChanges;
    private final WorkspaceApps apps;
    private final String scopes;
    private final String redirectUri;

    public SlackConnectionStrategy(
            OAuthStates oauthStates,
            SlackOAuthClient oauthClient,
            InstanceWebhooks providerChanges,
            WorkspaceApps apps,
            PublicApiUrls publicApiUrls) {
        this.oauthStates = oauthStates;
        this.oauthClient = oauthClient;
        this.providerChanges = providerChanges;
        this.apps = apps;
        this.scopes = String.join(",", DEFAULT_SCOPES);
        this.redirectUri = publicApiUrls.uri("/oauth/callback/slack").toASCIIString();
    }

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.SLACK;
    }

    @Override
    public ConnectInitiation.RedirectToVendor initiate(InitiateRequest request) {
        var app = apps.select(request.workspaceId(), kind())
                .filter(row -> row.nativeAppId() != null && !row.clientId().isBlank())
                .orElseThrow(
                        () -> new InvalidInputException("Register a Slack app for this workspace before you connect."));
        SignedState state = oauthStates.issue(request.workspaceId(), kind(), request.actorAccountId(), app.appId());
        StringBuilder url = new StringBuilder(AUTHORIZE_URL)
                .append('?')
                .append("client_id=")
                .append(enc(app.clientId()))
                .append("&scope=")
                .append(enc(scopes))
                .append("&state=")
                .append(enc(state.value()));
        url.append("&redirect_uri=").append(enc(redirectUri));
        return new ConnectInitiation.RedirectToVendor(URI.create(url.toString()), state);
    }

    @Override
    public ConnectFinalization finalizeConnect(ConnectionTarget target, Map<String, String> callbackParams) {
        String code = callbackParams == null ? null : callbackParams.get("code");
        if (code == null || code.isBlank()) {
            return new ConnectFinalization.Failed("Slack did not send an authorization code.");
        }
        // The exchange connects the app again at Slack, so it waits as each registration does.
        if (!providerChanges.providerChangesAllowed()) throw new PublicAddressNotConfirmedException();
        var appId = target.appId();
        var app = !kind().equals(target.kind()) || appId == null
                ? null
                : apps.find(target.workspaceId(), kind(), appId).orElse(null);
        if (app == null || app.nativeAppId() == null)
            return new ConnectFinalization.Failed("The Slack app changed. Start the connection again.");
        OAuthV2Access response;
        try {
            response = oauthClient.exchangeCode(app, code, redirectUri);
        } catch (SlackOAuthException refused) {
            if (!REFUSED_EXCHANGES.contains(refused.error())) throw refused;
            log.warn("Slack refused the OAuth code exchange: error={}", refused.error());
            return new ConnectFinalization.Failed(
                    ConnectFailure.APP_REFUSED,
                    "Slack refused the connection. Start it again, and if Slack refuses it again, ask your instance operator to check the Slack app settings.");
        }
        if (response.team() == null || response.team().id() == null) {
            return new ConnectFinalization.Failed("The Slack OAuth response names no Slack workspace.");
        }
        if (response.accessToken() == null || response.accessToken().isBlank()) {
            return new ConnectFinalization.Failed("The Slack OAuth response has no access_token.");
        }
        if (response.expiresIn() != null || response.refreshToken() != null) {
            return new ConnectFinalization.Failed(
                    ConnectFailure.TOKEN_ROTATION_ON, "Hephaestus does not support token rotation yet.");
        }
        if (!app.nativeAppId().equals(response.appId())) {
            return new ConnectFinalization.Failed("Slack authorized a different app. Start the connection again.");
        }
        SlackOAuthClient.BotIdentity identity = oauthClient.botIdentity(response.accessToken());
        if (!response.team().id().equals(identity.teamId())) {
            return new ConnectFinalization.Failed("Slack returned a different Slack workspace for the bot token.");
        }
        if (response.botUserId() != null && !response.botUserId().equals(identity.userId())) {
            return new ConnectFinalization.Failed("Slack returned conflicting bot identities.");
        }
        return new ConnectFinalization.Completed(
                response.team().id(),
                new BearerToken(response.accessToken(), null),
                response.team().name(),
                new SlackConfig(
                        response.team().id(),
                        identity.userId(),
                        SlackHeldResources.tokenFingerprint(response.accessToken()),
                        response.team().name(),
                        null,
                        identity.url(),
                        app.appId()));
    }

    @Override
    public String instanceNoun() {
        return "Slack workspace";
    }

    @Override
    public Optional<String> claimedInstance(Map<String, String> callbackParams) {
        return Optional.ofNullable(callbackParams.getOrDefault("team_id", callbackParams.get("team")));
    }

    /** Slack does not know the workspace's retention. It stays while the connection keeps its team. */
    @Override
    public ConnectionConfig reauthorized(ConnectionConfig current, ConnectionConfig verified) {
        var held = (SlackConfig) current;
        var fresh = (SlackConfig) verified;
        if (fresh.teamId() == null || !fresh.teamId().equals(held.teamId())) return fresh;
        return new SlackConfig(
                fresh.teamId(),
                fresh.botUserId(),
                fresh.botTokenFingerprint(),
                fresh.teamName(),
                held.retentionDays(),
                fresh.teamUrl(),
                fresh.oauthAppId());
    }

    /** {@link SlackResourceAdapter} revokes the token, but it does not remove the app from the Slack workspace. */
    @Override
    public Set<ProviderStep> stepsAfterDisconnect(boolean appInstallation) {
        return Set.of(ProviderStep.REMOVE_APP);
    }

    private static String enc(String value) {
        return value == null ? "" : URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
