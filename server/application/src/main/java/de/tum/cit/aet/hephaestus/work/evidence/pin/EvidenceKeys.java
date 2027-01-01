package de.tum.cit.aet.hephaestus.work.evidence.pin;

import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.work.evidence.PinnedSources;
import java.util.Map;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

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

    static String session(PinnedSources.Access access, JsonNode body) {
        var owner = switch (access.ownerKind()) {
            case "personal" ->
                Map.of("kind", "session", "address", "personal:" + access.workspaceId() + "/" + access.ownerId());
            case "case" -> Map.of("kind", "case", "id", access.ownerId());
            default -> throw new SecurityException();
        };
        if (access.accountId() <= 0
                || !access.audience().equals(EvidenceQuery.text(body, "audience"))
                || !body.path("owner").equals(EvidenceService.JSON.valueToTree(owner))
                || (access.ownerKind().equals("personal")
                        && !access.ownerId().equals(Long.toString(access.accountId())))) throw new SecurityException();
        return new CanonicalDigest()
                .add("session")
                .add(EvidenceService.JSON.writeValueAsString(access))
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
