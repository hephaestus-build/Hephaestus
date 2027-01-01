package de.tum.cit.aet.hephaestus.context.commands.spi;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;

/**
 * How the email about a connection problem names one tool. Notifications writes the email.
 *
 * @param credential what an admin stores to connect the tool
 * @param webhookAccess what lets Hephaestus register webhooks, or empty if no webhook belongs to one connection
 * @param refused what a refused credential stops
 * @param ended what happened when the tool itself ended the connection, while its data waits for its date, or empty
 *     if it cannot
 * @param erased the same once that data no longer waits
 * @param afterReconnect what a new connection does not bring back after the old one ended, or empty
 */
public record AlertTool(
        IntegrationKind kind,
        String providerUrl,
        String credential,
        String webhookAccess,
        String refused,
        String ended,
        String erased,
        String afterReconnect) {
    public static AlertTool syncing(IntegrationKind kind, String credential, String webhookAccess, String providerUrl) {
        return new AlertTool(
                kind,
                providerUrl,
                credential,
                webhookAccess,
                "Nothing syncs from %1$s while it refuses the " + credential + ".",
                "",
                "",
                "");
    }
}
