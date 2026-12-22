package de.tum.cit.aet.hephaestus.connections.slack;

import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/** What an answer of the Slack Web API says about the bot token of its request. */
@NamedInterface(name = "spi", propagate = false)
public enum SlackTokenAnswer {
    ACCEPTED,
    /** Slack does not accept the token, but does not say that it has ended: the address of this server can be the reason. */
    REFUSED,
    /** The token was revoked, or its app or Slack workspace is gone. */
    ENDED,
    /** The error is not about the token. */
    OTHER;

    /** @param error the {@code error} of an answer with {@code ok=false}, or null for {@code ok=true} */
    public static SlackTokenAnswer of(@Nullable String error) {
        return switch (error) {
            case null -> ACCEPTED;
            case "token_revoked", "account_inactive" -> ENDED;
            case "invalid_auth", "token_expired" -> REFUSED;
            default -> OTHER;
        };
    }
}
