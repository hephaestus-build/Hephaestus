package de.tum.cit.aet.hephaestus.platform.web;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import java.io.Serial;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/** A request that refuses a field it does not know. The JSON of a provider stays open. */
public interface ClosedInput {
    @JsonAnySetter
    default void rejectUnknownField(String field, @Nullable JsonNode value) {
        throw new UnknownField("Remove the key " + field + ".");
    }

    final class UnknownField extends InvalidInputException {
        @Serial
        private static final long serialVersionUID = 1L;

        public UnknownField(String message) {
            super(message);
        }
    }
}
