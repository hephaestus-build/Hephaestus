package de.tum.cit.aet.hephaestus.work.evidence;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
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
     * People whose words a run gets beside the pin.
     *
     * @param keys the {@link SourceDependencies#writer key} of each person
     * @param accounts the account of each person who had one when the words were recorded
     */
    record Writers(Set<String> keys, Set<Long> accounts) {
        public Writers {
            keys = Set.copyOf(keys);
            accounts = Set.copyOf(accounts);
        }
    }

    /**
     * Records {@code writers} with the pin, so that an erasure of one of them ends what the run got and said. Call it
     * after {@link #permits}, in the transaction that decides what the run gets. The writers are no condition of the
     * pin: the work itself can have lost their words since.
     */
    void addWriters(long workspaceId, JsonNode pin, Writers writers);

    /** Accounts covered by a current result receipt, absent if any source or the original authority is no longer valid. */
    Optional<List<Long>> resultAccounts(PinnedSources.Access access, UUID reviewId, UUID runId, JsonNode pin);

    /** Check the original capture and the current reader against every dependency before disclosing a trace. */
    String availability(PinnedSources.Access access, UUID reviewId, UUID runId, JsonNode pin, long reader);
}
