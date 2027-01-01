package de.tum.cit.aet.hephaestus.context.integrations.git.commit.util;

import lombok.experimental.UtilityClass;
import org.jspecify.annotations.Nullable;

/**
 * Shared helper methods used across commit-related services.
 */
@UtilityClass
public class CommitUtils {

    /**
     * Normalizes a value to a trimmed, non-empty string or {@code null}.
     *
     * @param value an object (typically obtained from a parsed JSON/GraphQL map)
     * @return the trimmed string, or {@code null} if the input is not a {@link String} or is blank
     */
    @Nullable
    public String normalizeString(@Nullable Object value) {
        if (!(value instanceof String s)) {
            return null;
        }
        String trimmed = s.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
