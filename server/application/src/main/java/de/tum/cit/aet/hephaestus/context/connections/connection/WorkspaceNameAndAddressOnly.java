package de.tum.cit.aet.hephaestus.context.connections.connection;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/** A request that contains provider credentials must not silently create a workspace without its connection. */
interface WorkspaceNameAndAddressOnly {
    @JsonAnySetter
    default void rejectUnknownField(String field, @Nullable JsonNode value) {
        throw new IllegalArgumentException("Only a display name and a workspace address are accepted.");
    }
}
