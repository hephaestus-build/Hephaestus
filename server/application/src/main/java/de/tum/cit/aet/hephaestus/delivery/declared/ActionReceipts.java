package de.tum.cit.aet.hephaestus.delivery.declared;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import org.jspecify.annotations.Nullable;

/**
 * Learns the outcome of each action that a session proposed. The owner of the sessions implements it. Hephaestus calls
 * it once for each action, in the transaction that saves the end of the action, so the receipt exists exactly when the
 * end does. It writes to the database only, and it never calls a tool.
 *
 * <p>The key is the only identity of an action. Who proposed it, and whom it is about, stay with the proposer under
 * that key.
 */
public interface ActionReceipts {
    void ended(Receipt receipt);

    /**
     * @param key the key under which the action was proposed
     * @param outcome an ended outcome, never {@link ActionOutcome#PENDING}
     * @param nativeId how the tool names what the action wrote; null when nothing is confirmed
     * @param reason why the action did not happen, in one sentence; null when it is confirmed
     */
    record Receipt(
            long workspaceId,
            String key,
            IntegrationKind tool,
            ActionName name,
            ActionOutcome outcome,
            @Nullable String nativeId,
            @Nullable String reason) {}
}
