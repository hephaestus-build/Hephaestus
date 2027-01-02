package de.tum.cit.aet.hephaestus.plans.definitions;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/** Refuses a field that the document does not have. Without this, a misspelled field would go away unseen. */
interface KnownFieldsOnly {
    @JsonAnySetter
    default void refuse(String field, @Nullable JsonNode value) {
        throw new IllegalArgumentException("A plan has no field " + field + ".");
    }
}
