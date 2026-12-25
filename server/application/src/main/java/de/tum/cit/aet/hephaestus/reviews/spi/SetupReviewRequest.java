package de.tum.cit.aet.hephaestus.reviews.spi;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.UUID;

/**
 * The one command that starts a review from a review setup (ADR 0167 decision 1). The setup gives the practices, the
 * budget and the audience; the request names only the item at its version. {@link ReviewRequest} stays the internal
 * request of every review.
 *
 * @param requestKey the same key returns the same review; the same key with another input is refused
 * @param requestedBy the account that asks: a person starts each review of a setup, never a schedule
 */
public record SetupReviewRequest(long workspaceId, UUID setupId, ReviewedItem item, UUID requestKey, long requestedBy) {

    /**
     * The key of a member's review of a submitted version: one review for each setup, version and set of practice
     * versions, and a new one after each review of them that failed or stopped partway ({@code retries}).
     *
     * @param practiceVersions the setup's practices with their current versions, in a stable order
     */
    public static UUID teamKey(UUID setupId, UUID versionId, String practiceVersions, long retries) {
        return nameBased(setupId, versionId + "/" + practiceVersions + "/" + retries);
    }

    /**
     * The key of a member's private review of a version that they captured: one review for each version and set of
     * practice versions, and a new one after each review of them that failed, stopped partway or was cancelled
     * ({@code retries}).
     */
    public static UUID privateKey(UUID versionId, String practiceVersions, long retries) {
        return nameBased(versionId, "private/" + practiceVersions + "/" + retries);
    }

    /** The JDK makes only version 3 (MD5); version 5 is the same layout over SHA-1. */
    static UUID nameBased(UUID namespace, String name) {
        MessageDigest sha1;
        try {
            sha1 = MessageDigest.getInstance("SHA-1");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-1 is a required JDK algorithm", e);
        }
        sha1.update(ByteBuffer.allocate(16)
                .putLong(namespace.getMostSignificantBits())
                .putLong(namespace.getLeastSignificantBits())
                .array());
        byte[] hash = sha1.digest(name.getBytes(StandardCharsets.UTF_8));
        hash[6] = (byte) ((hash[6] & 0x0f) | 0x50);
        hash[8] = (byte) ((hash[8] & 0x3f) | 0x80);
        var bits = ByteBuffer.wrap(hash, 0, 16);
        return new UUID(bits.getLong(), bits.getLong());
    }
}
