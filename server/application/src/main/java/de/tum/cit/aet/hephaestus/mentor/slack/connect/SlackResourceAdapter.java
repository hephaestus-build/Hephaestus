package de.tum.cit.aet.hephaestus.mentor.slack.connect;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.CredentialBundle;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter;
import de.tum.cit.aet.hephaestus.connections.slack.SlackTokenCheck;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.function.BooleanSupplier;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
public class SlackResourceAdapter implements ProviderResourceAdapter {
    private final ObjectProvider<SlackOAuthClient> oauth;

    public SlackResourceAdapter(ObjectProvider<SlackOAuthClient> oauth) {
        this.oauth = oauth;
    }

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.SLACK;
    }

    @Override
    public Removal remove(Resource resource, @Nullable CredentialBundle credential, BooleanSupplier beforeDispatch) {
        // The bot-user guard is not itself a separately revocable provider resource.
        if (resource.type() == ResourceType.BOT_USER) return Removal.ADMIN_CONFIRMATION;
        if (!(credential instanceof BearerToken bearer)
                || !resource.resourceId().equals(SlackTokenCheck.fingerprint(bearer.token())))
            return Removal.NEEDS_AUTHORIZATION;
        SlackOAuthClient client = oauth.getIfAvailable();
        if (client == null) return Removal.NEEDS_AUTHORIZATION;
        SlackOAuthClient.BotIdentity identity;
        try {
            identity = client.botIdentity(bearer.token());
        } catch (SlackOAuthException rejected) {
            if ("token_revoked".equals(rejected.getMessage())) return Removal.VERIFIED_ABSENT;
            if ("invalid_auth".equals(rejected.getMessage()) || "account_inactive".equals(rejected.getMessage()))
                return Removal.NEEDS_AUTHORIZATION;
            throw rejected;
        }
        if (!(identity.teamId() + "/" + identity.userId()).equals(resource.parentId())
                && !(identity.teamId() + "/*").equals(resource.parentId())) return Removal.DIFFERENT_OWNER;
        if (!beforeDispatch.getAsBoolean()) return Removal.CANCELLED;
        client.revokeStrict(bearer.token());
        // The exact token is spent; its separate bot-user guard still needs explicit confirmation.
        return Removal.TERMINAL_SUCCESS;
    }
}
