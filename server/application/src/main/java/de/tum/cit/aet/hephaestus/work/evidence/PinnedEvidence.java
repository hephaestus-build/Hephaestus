package de.tum.cit.aet.hephaestus.work.evidence;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/** Operations that may read object storage. The caller checks assignment ownership before calling them. */
public interface PinnedEvidence {
    /** A Mentor or Calibration session requests the current work only with an explicit null revision. */
    JsonNode resolve(PinnedSources.Access access, String key, JsonNode body);

    JsonNode read(PinnedSources.Access access, JsonNode body);

    boolean permitsCase(PinnedSources.Access access, UUID id, JsonNode pin);

    JsonNode readCase(PinnedSources.Access access, UUID id, JsonNode pin, JsonNode query);

    JsonNode saveCase(PinnedSources.Access access, UUID id, long itemId, String revision);

    JsonNode pin(PinnedSources.Access access, UUID reviewId, long itemId, String revision);

    JsonNode read(PinnedSources.Access access, UUID reviewId, UUID runId, JsonNode body);

    Optional<Map<String, PinnedSources.Entry>> verified(
            PinnedSources.Access access, UUID reviewId, UUID runId, JsonNode closure);

    /** Recheck after verification, in the same transaction that saves the result. */
    boolean permits(PinnedSources.Access access, UUID reviewId, UUID runId, JsonNode pin);

    /** Accounts covered by a current result receipt, absent if any source or the original authority is no longer valid. */
    Optional<List<Long>> resultAccounts(PinnedSources.Access access, UUID reviewId, UUID runId, JsonNode pin);

    /** Check the original capture and the current reader against every dependency before disclosing a trace. */
    String availability(PinnedSources.Access access, UUID reviewId, UUID runId, JsonNode pin, long reader);

    default boolean verify(PinnedSources.Access access, UUID reviewId, UUID runId, JsonNode closure) {
        return verified(access, reviewId, runId, closure).isPresent();
    }
}
