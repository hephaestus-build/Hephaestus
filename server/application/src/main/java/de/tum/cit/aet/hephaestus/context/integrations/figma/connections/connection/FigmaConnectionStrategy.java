package de.tum.cit.aet.hephaestus.context.integrations.figma.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identities.apps.WorkspaceApps.Registration;
import de.tum.cit.aet.hephaestus.accounts.identities.apps.WorkspaceApps;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.oauth.OAuthStates;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectFailure;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionTarget;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.OAuthToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.DisconnectEffects.ProviderStep;
import de.tum.cit.aet.hephaestus.context.connections.integrations.InstanceWebhooks;
import de.tum.cit.aet.hephaestus.context.connections.integrations.RedirectConnectionStrategy;
import de.tum.cit.aet.hephaestus.context.connections.integrations.TokenRenewal;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.FigmaApi;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.client.FigmaOAuth;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.PublicApiUrls;
import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.platform.web.errors.PublicAddressNotConfirmedException;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
final class FigmaConnectionStrategy implements RedirectConnectionStrategy, TokenRenewal {
    static final Set<String> REQUIRED = Set.of(
            "current_user:read",
            "file_content:read",
            "file_metadata:read",
            "file_versions:read",
            "file_comments:read",
            "file_comments:write",
            "webhooks:read",
            "webhooks:write");

    private final OAuthStates states;
    private final WorkspaceApps apps;
    private final FigmaOAuth oauth;
    private final InstanceWebhooks changes;
    private final PublicApiUrls urls;
    private final Clock clock;

    FigmaConnectionStrategy(
            OAuthStates states,
            WorkspaceApps apps,
            FigmaOAuth oauth,
            InstanceWebhooks changes,
            PublicApiUrls urls,
            Clock clock) {
        this.states = states;
        this.apps = apps;
        this.oauth = oauth;
        this.changes = changes;
        this.urls = urls;
        this.clock = clock;
    }

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.FIGMA;
    }

    private String redirect() {
        return urls.uri("/oauth/callback/figma").toASCIIString();
    }

    private static Set<String> scopes(Registration app) {
        var granted = Arrays.asList(app.scopes().split("[,\\s]+", -1));
        if (!granted.containsAll(REQUIRED))
            throw new InvalidInputException(
                    "The Figma app needs permission to read files and versions and to manage comments and webhooks.");
        var requested = new TreeSet<>(REQUIRED);
        if (granted.contains("folders:read")) requested.add("folders:read");
        return requested;
    }

    @Override
    public ConnectInitiation.RedirectToVendor initiate(InitiateRequest request) {
        var app = apps.select(request.workspaceId(), kind())
                .orElseThrow(() ->
                        new InvalidInputException("Ask an administrator to set up a Figma app for this workspace."));
        String scopes = String.join(" ", scopes(app));
        var state = states.issue(request.workspaceId(), kind(), request.actorAccountId(), app.appId());
        var url = oauth.authorize(app, redirect(), scopes, state.value());
        return new ConnectInitiation.RedirectToVendor(url, state);
    }

    @Override
    public ConnectFinalization finalizeConnect(ConnectionTarget target, Map<String, String> callbackParams) {
        var code = callbackParams.get("code");
        if (!target.kind().equals(kind())
                || target.appId() == null
                || code == null
                || code.isBlank()
                || code.length() > 4096) return new ConnectFinalization.Failed("Start the Figma connection again.");
        var selected = apps.find(target.workspaceId(), kind(), target.appId());
        if (selected.isEmpty())
            return new ConnectFinalization.Failed("This workspace can no longer use the selected Figma app.");
        if (!changes.providerChangesAllowed()) throw new PublicAddressNotConfirmedException();
        var app = selected.orElseThrow();
        try {
            boolean folders = scopes(app).contains("folders:read");
            var token = oauth.exchange(app, redirect(), code);
            var me = oauth.me(token);
            return new ConnectFinalization.Completed(
                    me.id(), token, me.handle(), new FigmaConfig(app.appId(), me.id(), folders, null));
        } catch (FigmaApi.Failure failure) {
            return failure.reason() == FigmaApi.Reason.REFUSED
                    ? new ConnectFinalization.Failed(
                            ConnectFailure.APP_REFUSED,
                            "Figma refused access. Check the app permissions and start again.")
                    : new ConnectFinalization.Failed("Hephaestus could not confirm the Figma account. Try again.");
        }
    }

    @Override
    public String instanceNoun() {
        return "Figma account";
    }

    @Override
    public Optional<String> claimedInstance(Map<String, String> callbackParams) {
        return Optional.empty();
    }

    @Override
    public ConnectionConfig reauthorized(ConnectionConfig current, ConnectionConfig verified) {
        return verified;
    }

    @Override
    public Set<ProviderStep> stepsAfterDisconnect(boolean appInstallation) {
        return Set.of(ProviderStep.REMOVE_APP);
    }

    @Override
    public Rule rule() {
        return new Rule(1, 0, Duration.ofMinutes(2));
    }

    @Override
    public Look look(Token token) {
        if (!(token.credential() instanceof OAuthToken grant)
                || !(token.config() instanceof FigmaConfig config)
                || !grant.appId().equals(config.oauthAppId())) return new NoAnswer(true, null);
        // After downtime the access token may already have expired. The refresh token is still usable.
        if (clock.instant().isBefore(grant.expiresAt())) {
            try {
                if (!config.providerAccountId().equals(oauth.me(grant).id())) return new NoAnswer(true, null);
            } catch (FigmaApi.Failure failed) {
                return new NoAnswer(failed.reason() == FigmaApi.Reason.REFUSED, null);
            }
        }
        return new Look.Accepted(LocalDate.ofInstant(grant.expiresAt(), ZoneOffset.UTC), null);
    }

    @Override
    public Renewal renew(Token token, LocalDate expiresAt) {
        if (!(token.credential() instanceof OAuthToken grant)
                || !(token.config() instanceof FigmaConfig config)
                || !grant.appId().equals(config.oauthAppId())) return new NoAnswer(true, null);
        var app = apps.find(token.workspaceId(), kind(), grant.appId());
        if (app.isEmpty()) return new NoAnswer(true, null);
        try {
            var next = oauth.refresh(app.orElseThrow(), grant);
            if (!config.providerAccountId().equals(oauth.me(next).id())) return new NoAnswer(true, null);
            return new Renewal.Renewed(next);
        } catch (FigmaApi.Failure failed) {
            return new NoAnswer(failed.reason() == FigmaApi.Reason.REFUSED, null);
        }
    }
}
