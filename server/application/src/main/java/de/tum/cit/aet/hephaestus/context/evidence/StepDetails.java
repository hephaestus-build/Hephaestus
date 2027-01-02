package de.tum.cit.aet.hephaestus.context.evidence;

import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/**
 * The kept text of each step of a run. It lives beside the pinned work of the review, with the same people, sources and
 * expiry.
 */
public interface StepDetails {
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
    Detail detail(
            PinnedSources.Access access,
            UUID reviewId,
            UUID runId,
            JsonNode pin,
            String id,
            String digest,
            long viewer);

    /** The reviews are about to be deleted. The caller holds the transaction of the workspace. */
    void retireDetails(long workspaceId, List<UUID> reviewIds);

    /** End the text of these steps of a run and nothing else of its review. A repeated call changes nothing. */
    void retireDetails(long workspaceId, UUID runId, List<String> ids);
}
