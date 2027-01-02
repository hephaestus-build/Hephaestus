package de.tum.cit.aet.hephaestus.platform.privacy.spi;

import java.util.List;
import tools.jackson.databind.JsonNode;

/** The owning module registers all of its stores together. */
public interface PersonDataCatalog {
    List<PersonDataContributor> contributors();

    /** Connection, inbox and provider adapters register independently. The shared owner names no provider. */
    interface ProviderStores extends PersonDataCatalog {
        List<ProviderTable> providerTables();
    }

    /** Each part of Accounts registers its own stores. The owner names no part, because the audit part is above it. */
    interface AccountStores extends PersonDataCatalog {}

    interface ConnectionStores extends PersonDataCatalog {}

    interface WorkStores extends PersonDataCatalog {}

    interface ConversationStores extends PersonDataCatalog {}

    /** A local store projects only the selected keys, using the original scope for redaction.
     * The removal registry only needs the contributor. */
    interface Store extends PersonDataContributor {
        /**
         * Use the frozen row keys unless the store documents why it includes current rows. Never resolve the
         * person again. For proof about other people, disclose only the IDs and counts needed for cleanup.
         */
        List<JsonNode> export(PersonDataSelection selection, PersonScope frozenScope);
    }
}
