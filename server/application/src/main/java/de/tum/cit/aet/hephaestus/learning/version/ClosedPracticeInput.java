package de.tum.cit.aet.hephaestus.learning.version;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import de.tum.cit.aet.hephaestus.platform.web.ClosedInput;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/** A practice also names the contract line, which older files still carry. */
public interface ClosedPracticeInput extends ClosedInput {
    @Override
    @JsonAnySetter
    default void rejectUnknownField(String field, @Nullable JsonNode value) {
        throw new UnknownField(messageFor(field));
    }

    static String messageFor(String field) {
        return "contract".equals(field) ? "Remove the contract line from reads." : "Remove the key " + field + ".";
    }
}
