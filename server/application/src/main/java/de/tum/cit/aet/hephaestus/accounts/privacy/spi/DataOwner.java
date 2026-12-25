package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

import java.util.List;
import java.util.Map;
import java.util.Set;
import tools.jackson.databind.JsonNode;

/** One module's part of the person's file. Only the runner assembles the document. */
public interface DataOwner {
    enum Owner {
        MENTOR,
        REVIEWS,
        PRACTICES,
        WORK,
        DELIVERY,
        AI,
        CONNECTIONS,
        WORKSPACES,
        INSTANCE,
        ACCOUNTS
    }

    Owner owner();

    Set<String> stores();

    List<Section> export(ExportRequest request);

    sealed interface ExportRequest permits Current, Frozen {}

    record Current(long accountId) implements ExportRequest {}

    /** The original scope and the visible keys of this module alone. */
    record Frozen(PersonScope scope, Map<String, PersonDataSelection> selections) implements ExportRequest {
        public Frozen {
            selections = Map.copyOf(selections);
        }
    }

    /** The name is the existing file key. The value holds only the fields that the owner chose to disclose. */
    record Section(String name, JsonNode value) {}
}
