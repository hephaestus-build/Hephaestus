package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

import java.util.List;
import tools.jackson.databind.JsonNode;

/** The owning module registers all of its stores together. */
public interface PersonDataCatalog {
    List<PersonDataContributor> contributors();

    /** A local store projects only the selected keys, using the original scope for redaction.
     * The removal registry only needs the contributor. */
    interface Store extends PersonDataContributor {
        List<JsonNode> export(PersonDataSelection selection, PersonScope frozenScope);
    }
}
