package de.tum.cit.aet.hephaestus.context.connections.integrations;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;

/**
 * Asks the provider about the stored credential of one connection. Each tool has one. It only reads: it sends no message
 * and changes nothing at the provider.
 */
public interface ConnectionCheck {
    IntegrationKind kind();

    /**
     * @throws de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException if the workspace has no active
     *     connection of this tool with the ID, or the connection has no credential
     */
    Answer check(long workspaceId, long connectionId);

    sealed interface Answer {
        record Known(ConnectionCheckDTO state) implements Answer {}

        /** The provider said nothing about the credential, so this is no refusal. */
        record Unknown(TokenCheck.Answer.Unanswered why) implements Answer {}
    }
}
