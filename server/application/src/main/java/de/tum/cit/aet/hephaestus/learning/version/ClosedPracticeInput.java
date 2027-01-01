package de.tum.cit.aet.hephaestus.learning.version;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import java.io.Serial;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/** Closed practice inputs reject unrecognized fields without changing provider JSON handling. */
public interface ClosedPracticeInput {
    @JsonAnySetter
    default void rejectUnknownField(String field, @Nullable JsonNode value) {
        throw new UnknownField(field);
    }

    final class UnknownField extends InvalidInputException {
        @Serial
        private static final long serialVersionUID = 1L;

        UnknownField(String field) {
            super(messageFor(field));
        }

        static String messageFor(String field) {
            return "contract".equals(field) ? "Remove the contract line from reads." : "Remove the key " + field + ".";
        }
    }
}
