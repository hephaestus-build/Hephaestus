package de.tum.cit.aet.hephaestus.work.evidence;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/** Operations that may read object storage. The caller checks assignment ownership before calling them. */
public interface PinnedEvidence {
    /**
     * An erasure cannot find the words of a person whom the source does not name, such as a quote or an old line. They
     * go with the copy, so no grant can keep a copy longer. The text of each step inherits this expiry.
     */
    Duration LONGEST = Duration.ofDays(30);

    /** A Mentor or Calibration session requests the current work only with an explicit null revision. */
    JsonNode resolve(PinnedSources.Access access, String key, JsonNode body);

    JsonNode read(PinnedSources.Access access, JsonNode body);

    JsonNode pin(PinnedSources.Access access, UUID reviewId, long itemId, String revision);

    JsonNode read(PinnedSources.Access access, UUID reviewId, UUID runId, JsonNode body);

    /** The caller authenticates the assignment and supplies the operation separately from its arguments. */
    JsonNode read(
            PinnedSources.Access access, UUID reviewId, UUID runId, String operation, JsonNode pin, JsonNode input);

    /**
     * @param cited the sources that the closure quotes, by their source
     * @param sections the texts of the pin, also those that the closure does not quote. The other files of a
     *     {@link SourceOperations.Tree} are not among them
     */
    record Verified(Map<String, PinnedSources.Entry> cited, List<SourceOperations.Section> sections) {
        public Verified {
            cited = Map.copyOf(cited);
            sections = List.copyOf(sections);
        }
    }

    Optional<Verified> verified(PinnedSources.Access access, UUID reviewId, UUID runId, JsonNode closure);

    /** Recheck after verification, in the same transaction that saves the result. */
    boolean permits(PinnedSources.Access access, UUID reviewId, UUID runId, JsonNode pin);

    /**
     * Erases all that the runs of these reviews kept: the pinned work and the text of each step. The results stay. The
     * caller holds the transaction of the workspace.
     */
    void erase(long workspaceId, List<UUID> reviewIds);

    /** Accounts covered by a current result receipt, absent if any source or the original authority is no longer valid. */
    Optional<List<Long>> resultAccounts(PinnedSources.Access access, UUID reviewId, UUID runId, JsonNode pin);

    /** Check the original capture and the current reader against every dependency before disclosing a trace. */
    String availability(PinnedSources.Access access, UUID reviewId, UUID runId, JsonNode pin, long reader);
}
