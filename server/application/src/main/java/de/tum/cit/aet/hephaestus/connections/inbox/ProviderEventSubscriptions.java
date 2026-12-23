package de.tum.cit.aet.hephaestus.connections.inbox;

import java.util.List;
import java.util.Map;

/**
 * Which connection routes match a provider delivery. The receiver checks their current lifecycle state before it
 * stores anything, in the same transaction as this subscription read.
 */
public interface ProviderEventSubscriptions {

    /** A connection whose configured route matches, before the receiver checks its lifecycle state. */
    record Subscription(long workspaceId, long connectionId) {}

    /**
     * Matching connections in workspace/id order, including inactive ones whose rejection must be recorded.
     *
     * @param headers the headers that the inbox stores with the delivery
     */
    List<Subscription> subscribers(String subject, Map<String, String> headers);
}
