package de.tum.cit.aet.hephaestus.connections.slack;

import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter;
import org.springframework.modulith.NamedInterface;

/** Asks Slack about a stored bot token. */
@NamedInterface(name = "provider", propagate = false)
public interface SlackTokenCheck {
    /**
     * True only when Slack says that this token has ended, false only when Slack accepts it for {@code teamId}.
     * Any other answer, or none, is an exception: it proves neither.
     */
    boolean isRevoked(String teamId, BearerToken token);

    /** Names a token without telling it. Stored rows hold this value, so its input never changes. */
    static String fingerprint(String token) {
        return ProviderResourceAdapter.fingerprint("hephaestus/slack-bot-token/v1" + token);
    }
}
