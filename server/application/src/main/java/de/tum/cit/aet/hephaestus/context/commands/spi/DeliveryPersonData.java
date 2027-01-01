package de.tum.cit.aet.hephaestus.context.commands.spi;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCatalog;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * The catalog of a module above Actions whose stores belong to the person data of delivery. Notifications has it for
 * the notification preferences: their stores, their part of the person's export, and their erasure.
 */
public interface DeliveryPersonData extends PersonDataCatalog {
    /** The preferences of the account for its export. */
    JsonNode preferences(long accountId, ObjectMapper mapper);

    /** Clears what refers to the account, in the transaction that ends it. */
    void eraseAccount(long accountId);
}
