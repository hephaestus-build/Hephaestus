package de.tum.cit.aet.hephaestus.work.evidence;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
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

    /** One piece of the text that a step recorded. The pieces of a step share its id and the digest of the whole text. */
    record DetailPart(String id, String digest, int part, int parts, String text) {}

    /** The text, or the reason that nobody can open it. */
    record Detail(String state, @Nullable String text) {}

    /** Keep the piece beside the pin, with the same people, sources and expiry. A repeated call stores nothing new. */
    default void keepDetail(PinnedSources.Access access, UUID reviewId, UUID runId, JsonNode pin, DetailPart part) {
        keepDetail(access, reviewId, runId, pin, part, List.of());
    }

    /** The kept text of a step of another run. */
    record KeptDetail(UUID runId, String id) {}

    /**
     * Keep the piece also for the people, the sources and the expiry of the texts that it continues. Each of these texts
     * already carries those of the texts before it. Give the same list for every piece of a text. It fails if one of them
     * is gone.
     */
    void keepDetail(
            PinnedSources.Access access,
            UUID reviewId,
            UUID runId,
            JsonNode pin,
            DetailPart part,
            List<KeptDetail> continued);

    /** The caller has checked the reader. */
    Detail detail(PinnedSources.Access access, UUID reviewId, UUID runId, JsonNode pin, String id, String digest);

    /** The reviews are about to be deleted. The caller holds the transaction of the workspace. */
    void retireDetails(long workspaceId, List<UUID> reviewIds);

    /** End the text of these steps of a run and nothing else of its review. A repeated call changes nothing. */
    void retireDetails(long workspaceId, UUID runId, List<String> ids);

    default boolean verify(PinnedSources.Access access, UUID reviewId, UUID runId, JsonNode closure) {
        return verified(access, reviewId, runId, closure).isPresent();
    }
}
