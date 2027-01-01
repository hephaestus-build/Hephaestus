package de.tum.cit.aet.hephaestus.context.connections.integrations;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;

/**
 * Asks the provider about the token that Hephaestus stores for one connection. A tool has one only if its provider
 * answers such a question.
 */
public interface StoredTokenCheck {
    IntegrationKind kind();

    /**
     * @throws de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException if the workspace has no active
     *     connection of this tool with the ID, or the connection has no token
     */
    Answer check(long workspaceId, long connectionId);

    sealed interface Answer {
        record Known(ConnectionTokenStateDTO state) implements Answer {}

        /** The provider said nothing about the token, so this is no refusal. */
        record Unknown(TokenCheck.Answer.Unanswered why) implements Answer {}
    }
}
