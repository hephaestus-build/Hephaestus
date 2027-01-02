package de.tum.cit.aet.hephaestus.context.integrations.slack.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.RemovalCredentials;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply.ThrottleException;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderResource;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderResource.ResourceType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderResourceAdapter;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
public class SlackResourceAdapter implements ProviderResourceAdapter {
    private final ObjectProvider<SlackOAuthClient> oauth;
    private final RemovalCredentials credentials;

    public SlackResourceAdapter(ObjectProvider<SlackOAuthClient> oauth, RemovalCredentials credentials) {
        this.oauth = oauth;
        this.credentials = credentials;
    }

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.SLACK;
    }

    @Override
    public Removal remove(
            ProviderResource resource, List<WorkspaceConnectionRef> owners, BooleanSupplier beforeDispatch) {
        // The bot-user guard is not itself a separately revocable provider resource.
        if (resource.type() == ResourceType.BOT_USER) return Removal.ADMIN_CONFIRMATION;
        if (!(credentials.removalCredential(resource, owners).orElse(null) instanceof BearerToken bearer)
                || !resource.resourceId().equals(SlackHeldResources.tokenFingerprint(bearer.token())))
            return Removal.NEEDS_AUTHORIZATION;
        SlackOAuthClient client = oauth.getIfAvailable();
        if (client == null) return Removal.NEEDS_AUTHORIZATION;
        SlackOAuthClient.BotIdentity identity;
        try {
            identity = client.botIdentity(bearer.token());
        } catch (SlackOAuthException rejected) {
            if (rejected.getCause() instanceof ThrottleException) return Removal.LIMITED;
            return switch (rejected.error()) {
                case "token_revoked" -> Removal.VERIFIED_ABSENT;
                case "invalid_auth", "account_inactive" -> Removal.NEEDS_AUTHORIZATION;
                default -> Removal.AWAITING_CONFIRMATION;
            };
        }
        String team = Objects.requireNonNull(identity.teamId());
        if (!(team + "/" + identity.userId()).equals(resource.parentId()) && !(team + "/*").equals(resource.parentId()))
            return Removal.DIFFERENT_OWNER;
        if (!beforeDispatch.getAsBoolean()) return Removal.CANCELLED;
        try {
            client.revokeStrict(team, bearer.token());
        } catch (SlackOAuthException unconfirmed) {
            return unconfirmed.getCause() instanceof ThrottleException
                    ? Removal.LIMITED
                    : Removal.AWAITING_CONFIRMATION;
        }
        // The exact token is spent; its separate bot-user guard still needs explicit confirmation.
        return Removal.TERMINAL_SUCCESS;
    }
}
