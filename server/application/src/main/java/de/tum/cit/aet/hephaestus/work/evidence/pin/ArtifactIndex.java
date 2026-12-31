package de.tum.cit.aet.hephaestus.work.evidence.pin;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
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
            @Nullable UUID reviewId) {}

    record Stored(
            UUID id,
            Instant expiresAt,
            String state,
            @Nullable String version,
            @Nullable Metadata metadata) {}

    Optional<Stored> find(long workspaceId, String request);

    Optional<String> requestFor(long workspaceId, UUID id);

    boolean hold(long workspaceId, UUID id);

    boolean begin(long workspaceId, String request, UUID id, Instant expires, Metadata metadata);

    /** People whose words a run got beside its copy. An erasure finds the copy by them too. */
    void addPeople(long workspaceId, UUID id, Collection<String> writers, Collection<Long> accounts);

    /** Adds to {@code id} the people that were added to each of {@code others}. */
    void addPeopleOf(long workspaceId, UUID id, Collection<UUID> others);

    boolean publish(long workspaceId, UUID id, String version);

    void retireDetails(long workspaceId, List<UUID> reviews);

    void retireRequests(long workspaceId, List<String> requests);
}
