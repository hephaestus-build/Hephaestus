package de.tum.cit.aet.hephaestus.context.evidence;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/** Operations that may read object storage. The caller checks assignment ownership before calling them. */
public interface PinnedEvidence {
    JsonNode pin(PinnedSources.Access access, UUID reviewId, long itemId, String revision);

    /** The caller authenticates the assignment and supplies the operation separately from its arguments. */
    JsonNode read(
            PinnedSources.Access access, UUID reviewId, UUID runId, String operation, JsonNode pin, JsonNode input);

    /** The verified receipts of this Check, with the sources of every successful open, including uncited ones. */
    record Reads(UUID checkId, Set<UUID> receipts, Set<SourceKind> opened) {
        public Reads(Set<UUID> receipts, Set<SourceKind> opened) {
            this(UUID.randomUUID(), receipts, opened);
        }

        public static Reads empty() {
            return new Reads(Set.of(), Set.of());
        }

        public Reads {
            receipts = Set.copyOf(receipts);
            opened = Set.copyOf(opened);
        }
    }

    /**
     * @param cited the sources that the closure quotes, by their source
     * @param sections the texts of the pin, also those that the closure does not quote
     */
    record Verified(
            Map<String, PinnedSources.Entry> cited,
            List<SourceOperations.Section> sections,
            List<Set<UUID>> findings,
            Reads reads) {
        public Verified {
            cited = Map.copyOf(cited);
            sections = List.copyOf(sections);
            findings = List.copyOf(findings);
        }
    }

    Optional<Verified> verified(PinnedSources.Access access, UUID reviewId, UUID runId, JsonNode closure);

    /** Compare the verified reads before starting the transaction that creates this Check. */
    ScopedValue.Carrier prepareAdmission(ReadVersions.Check check, Set<UUID> receipts);

    /** The caller has persisted this Finding in the same transaction. */
    void keepCheck(long workspaceId, UUID review, UUID check, Set<UUID> receipts);

    void keepFinding(long workspaceId, UUID review, UUID manifest, UUID finding, Set<UUID> inputs);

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
