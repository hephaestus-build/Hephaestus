package de.tum.cit.aet.hephaestus.work.evidence.pin;

import de.tum.cit.aet.hephaestus.work.evidence.EvidenceWriters;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

interface ArtifactIndex {
    /** The authority of a step's text. Its readers are those of the pin. */
    String DETAIL = "run-detail";

    record Metadata(
            String requestDigest,
            String authority,
            JsonNode pin,
            int bytes,
            List<Long> accounts,
            List<String> dependencies,
            @Nullable UUID reviewId,
            ObjectKey key) {
        Metadata(
                String requestDigest,
                String authority,
                JsonNode pin,
                int bytes,
                List<Long> accounts,
                List<String> dependencies,
                @Nullable UUID reviewId) {
            this(requestDigest, authority, pin, bytes, accounts, dependencies, reviewId, ObjectKey.generate());
        }
    }

    record Stored(
            UUID id,
            @Nullable Instant expiresAt,
            String state,
            @Nullable String version,
            @Nullable Metadata metadata,
            boolean retained) {
        /** A published object may still await its first reference or physical deletion. */
        boolean expiredForRead(Instant now) {
            return state.equals("expired") || expired(now) || (state.equals("ready") && !retained);
        }

        boolean expired(Instant now) {
            return expiresAt != null && !now.isBefore(expiresAt);
        }
    }

    Optional<Stored> find(long workspaceId, String request);

    Optional<String> requestFor(long workspaceId, UUID id);

    Optional<UUID> version(long workspaceId, String identity);

    boolean hold(long workspaceId, UUID id);

    boolean begin(long workspaceId, String request, UUID id, @Nullable Instant expires, Metadata metadata);

    /** After publication, retain every part of this manifest in one transaction. */
    void retainCapture(long workspaceId, UUID manifest, String kind, UUID owner, String authority);

    void recordRead(
            long workspaceId,
            UUID object,
            String kind,
            UUID owner,
            String authority,
            JsonNode address,
            @Nullable Long connectionId);

    void keepCheck(long workspaceId, UUID review, UUID check, Set<UUID> receipts);

    List<UUID> receipts(long workspaceId, UUID check);

    Map<UUID, Instant> times(long workspaceId, Collection<UUID> checks);

    void keepFinding(long workspaceId, UUID review, UUID manifest, UUID finding, Set<UUID> inputs);

    void endTrace(long workspaceId, UUID owner);

    void release(long workspaceId, String kind, UUID owner);

    Optional<JsonNode> previous(long workspaceId, String authority, JsonNode address);

    List<JsonNode> reads(long workspaceId, String authority);

    List<UUID> opened(long workspaceId, String kind, UUID owner);

    List<JsonNode> projections(long workspaceId, Collection<UUID> parts);

    List<JsonNode> referring(long workspaceId, String target);

    /** Includes the sources of opened parts and the {@link EvidenceWriters writers} of earlier steps. */
    void addPeopleOf(long workspaceId, UUID id, Collection<UUID> others);

    boolean publish(long workspaceId, UUID id, String version);

    void retireDetails(long workspaceId, List<UUID> reviews);

    /** Ends every copy of these reviews, also the text of their steps. */
    void retireReviews(long workspaceId, List<UUID> reviews);

    void retireRequests(long workspaceId, List<String> requests);
}
