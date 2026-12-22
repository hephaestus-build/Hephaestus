package de.tum.cit.aet.hephaestus.connections.slack;

import de.tum.cit.aet.hephaestus.connections.spi.ApiCredentialProvider.BearerToken;
import org.springframework.modulith.NamedInterface;

/** Asks Slack about a stored bot token. */
@NamedInterface(name = "provider", propagate = false)
public interface SlackTokenCheck {
    /**
     * True only when Slack says that this token has ended, false only when Slack accepts it for {@code teamId}.
     * Any other answer, or none, is an exception: it proves neither.
     */
    boolean isRevoked(String teamId, BearerToken token);
}
