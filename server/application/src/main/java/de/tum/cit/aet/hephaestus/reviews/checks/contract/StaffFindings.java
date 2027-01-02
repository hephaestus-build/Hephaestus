package de.tum.cit.aet.hephaestus.reviews.checks.contract;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** What an admin reads about the Findings of the reviews that staff may read. */
public interface StaffFindings {
    /**
     * These versions of Findings. A version is missing when it does not exist, when only a person may read its review, or
     * while the erasure of a person runs whom it is about or whom it quotes. The caller has bound the workspace, and
     * shows the statement only to a reader who can open the item.
     */
    Map<UUID, Said> of(long workspaceId, Collection<UUID> versionIds);

    /**
     * @param itemVersion the version of the item that it is about
     * @param checks the answers that it explains, in the order in which they were given
     */
    record Said(
            UUID findingId,
            long itemId,
            String itemVersion,
            String statement,
            List<Practice> practices,
            List<Check> checks) {
        public Said {
            practices = List.copyOf(practices);
            checks = List.copyOf(checks);
        }
    }

    record Practice(String key, String name) {}

    /** @param answer the option that was chosen, or null when the question did not apply or stayed open */
    record Check(UUID id, String question, @Nullable String answer) {}
}
