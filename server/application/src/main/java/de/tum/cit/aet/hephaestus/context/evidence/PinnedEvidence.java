package de.tum.cit.aet.hephaestus.context.evidence;

import de.tum.cit.aet.hephaestus.context.entities.items.SourceKind;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceOperations;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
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

    /** One comment, commit or file of the item, at its version. */
    record Place(String part, String member, String version) {}

    /** Who made a place, and when, as the tool tells it. */
    record Maker(PersonIdentity who, Instant at) {}

    /** Where a page is. The item can be a linked one, and the member is absent when the page is of the whole part. */
    record Address(
            long item,
            @Nullable Long connection,
            String version,
            String part,
            @Nullable String member) {
        public Spot spot() {
            return new Spot(item, part, member);
        }
    }

    /** The item that a search looked at, which can be a linked one, and its version then. */
    record Searched(long item, @Nullable Long connection, String version) {}

    /** A place of an item at any version. The member is absent when it is the whole part. */
    record Spot(long item, String part, @Nullable String member) {}

    /**
     * @param connection the connection that the run read the reviewed item through. Submitted work has none
     * @param cited the sources that the result quotes, by their source
     * @param addresses where each source is
     * @param searched what each receipt looked at, by its id. One that looked for items is absent
     * @param makers the maker of each place that the run opened. A place without a byline is absent
     * @param people who holds each role of the item, when the run opened the item itself. The tool may not name a role
     * @param listed each place that a complete listing of its part holds, by the part
     * @param read the parts and relations that the run read to their end
     * @param digests the digest of the text of each place that the run read to its end. It changes only with the text
     */
    record VerifiedResult(
            @Nullable Long connection,
            Map<String, PinnedSources.Entry> cited,
            Map<String, Address> addresses,
            Map<String, Searched> searched,
            Map<Place, Maker> makers,
            Map<String, Set<PersonIdentity>> people,
            Map<String, Set<Place>> listed,
            Set<String> read,
            Map<Spot, String> digests) {
        public VerifiedResult {
            cited = Map.copyOf(cited);
            addresses = Map.copyOf(addresses);
            searched = Map.copyOf(searched);
            makers = Map.copyOf(makers);
            people = Map.copyOf(people);
            listed = Map.copyOf(listed);
            read = Set.copyOf(read);
            digests = Map.copyOf(digests);
        }
    }

    /** Replays what the run read, and proves each subject, quote and absence of its result with it. */
    Optional<VerifiedResult> verifiedResult(PinnedSources.Access access, UUID reviewId, UUID runId, JsonNode result);

    /** Compare the verified reads before starting the transaction that creates this Check. */
    ScopedValue.Carrier prepareAdmission(ReadVersions.Check check, Set<UUID> receipts);

    /** The caller has persisted this Finding in the same transaction. */
    void keepCheck(long workspaceId, UUID review, UUID check, Set<UUID> receipts);

    void keepFinding(long workspaceId, UUID review, UUID manifest, UUID finding, Set<UUID> inputs);

    /** Recheck after verification, in the same transaction that saves the result. */
    boolean permits(PinnedSources.Access access, UUID reviewId, UUID runId, JsonNode pin);

    /** Whether a refusal of this item can end soon: its source reads again who can open it. */
    boolean confirmsReaders(PinnedSources.Access access, long itemId, String revision);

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
