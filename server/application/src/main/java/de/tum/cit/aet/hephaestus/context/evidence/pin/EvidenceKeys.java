package de.tum.cit.aet.hephaestus.context.evidence.pin;

import de.tum.cit.aet.hephaestus.context.evidence.PinnedSources;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import java.util.UUID;

/** The digests that name a capture and bind it to the one that may read it. */
final class EvidenceKeys {
    private EvidenceKeys() {}

    static String authority(PinnedSources.Access access, UUID review) {
        return new CanonicalDigest()
                .add(Long.toString(access.workspaceId()))
                .add(review.toString())
                .add(access.audience())
                .add(Long.toString(access.accountId()))
                .add(Long.toString(access.generation()))
                .hex();
    }

    static String request(UUID review, long itemId) {
        return new CanonicalDigest()
                .add("review")
                .add(review.toString())
                .add(Long.toString(itemId))
                .hex();
    }

    static String detailKey(UUID runId, String id, int part) {
        return new CanonicalDigest()
                .add("detail")
                .add(runId.toString())
                .add(id)
                .addInt(part)
                .hex();
    }

    /** The key of an object that holds a further part of the capture {@code key}. */
    static String part(String key, int part) {
        return new CanonicalDigest().add("capture-part").add(key).addInt(part).hex();
    }
}
