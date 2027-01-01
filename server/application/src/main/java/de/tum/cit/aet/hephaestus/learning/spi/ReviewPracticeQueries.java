package de.tum.cit.aet.hephaestus.learning.spi;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/** Workspace snapshots for review selection and interpretation. Batches omit missing and foreign keys. */
public interface ReviewPracticeQueries {
    /** A practice can belong to a group even when the group is hidden from the standings. */
    record PracticeGroupFacts(
            String slug,
            String name,
            @Nullable String description,
            @Nullable String icon,
            @Nullable String color) {}

    /** A pin keeps the definition as recorded, including fields that earlier versions could omit. */
    record PracticeVersionFacts(
            long workspaceId,
            long id,
            long practiceId,
            String practiceSlug,
            int number,
            @Nullable String name,
            String reviewDigest,
            long meaningKey,
            JsonNode definition) {
        public PracticeVersionFacts {
            definition = definition.deepCopy();
        }

        /** A workspace batch can contain pins for several practices. Only the owner's pin applies. */
        public static @Nullable PracticeVersionFacts pinned(
                Map<Long, PracticeVersionFacts> versions, long practiceId, @Nullable Long versionId) {
            var pin = versionId == null ? null : versions.get(versionId);
            return pin != null && pin.practiceId() == practiceId ? pin : null;
        }

        @Override
        public JsonNode definition() {
            return definition.deepCopy();
        }
    }

    /**
     * Selection and standing need the definition in effect when the practice was read. A stopped practice stays in use
     * with its definition, but Hephaestus starts no review of it.
     *
     * @param stoppedAt when an admin last stopped the practice, also after a resume; null if none ever did
     */
    record PracticeFacts(
            long workspaceId,
            long id,
            String slug,
            PracticeKind kind,
            int position,
            @Nullable PracticeGroupFacts group,
            PracticeVersionFacts current,
            boolean stopped,
            @Nullable Instant stoppedAt) {
        /**
         * Whether the practice is stopped now, or an admin stopped it at {@code since} or later. A review that was
         * asked for before a stop stays undone after the resume.
         */
        public boolean stoppedSince(Instant since) {
            return stopped || (stoppedAt != null && !stoppedAt.isBefore(since));
        }
    }

    /** Standings consider every practice in use, including stopped ones and those with feedback off. */
    List<PracticeFacts> inUse(long workspaceId);

    /** An item review can select only practices for its kind. */
    List<PracticeFacts> inUseForKind(long workspaceId, ItemKind kind);

    /** Results and setup selections need the current definitions of only the practices they name. */
    Map<Long, PracticeFacts> inUseById(long workspaceId, Set<Long> practiceIds);

    /** Resolve a team's choices without exposing draft practices. */
    Map<String, Long> idsInUse(long workspaceId, Set<String> slugs);

    /** A trial can name a draft before anyone puts it in use. */
    Optional<PracticeFacts> forTrial(long workspaceId, long practiceId);

    /** Review pins can refer to an older or proposed version, including one owned by a draft. */
    Map<Long, PracticeVersionFacts> versions(long workspaceId, Set<Long> versionIds);

    /** Earlier standings compare against the meaning key of the version in effect by that time, excluding trials. */
    Map<Long, Long> meaningKeysAt(long workspaceId, Set<Long> practiceIds, Instant at);

    /** Standings follow the workspace's group order, with names breaking position ties. */
    List<PracticeGroupFacts> shownGroups(long workspaceId);
}
