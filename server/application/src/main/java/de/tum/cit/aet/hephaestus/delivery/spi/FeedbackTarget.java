package de.tum.cit.aet.hephaestus.delivery.spi;

import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemVersion;
import org.jspecify.annotations.Nullable;

/**
 * The work that a message goes to.
 *
 * @param version the version that the finding holds. The place already has its commits
 * @param commandCommentId identifies a reply on this work. It never selects the work or its connection
 * @param place where the work is at the provider. Null when the workspace cannot reach it now, so no write can start
 */
public record FeedbackTarget(
        ItemRef item,
        WorkspaceConnectionRef integration,
        ItemVersion version,
        @Nullable Long commandCommentId,
        @Nullable Place place) {
    public FeedbackTarget(ItemRef item, WorkspaceConnectionRef integration, ItemVersion version) {
        this(item, integration, version, null, null);
    }

    /** The same work at the place that it has now. */
    public FeedbackTarget at(@Nullable Place now) {
        return new FeedbackTarget(item, integration, version, commandCommentId, now);
    }

    /** @throws FeedbackNotSentException when the workspace cannot reach the work now */
    public Place reachable() {
        if (place == null) throw new FeedbackNotSentException("The workspace cannot reach the work");
        return place;
    }

    /**
     * @param serverUrl the address of the provider instance that owns the work
     * @param subject the path and the number of the work, as the provider writes them
     * @param nativeId the provider's own ID of the work, which proves that the number still names it
     * @param base the commit that the reviewed version is compared with; null when the version has none
     * @param head the reviewed commit; null when the version names none
     */
    public record Place(
            String serverUrl,
            String subject,
            long nativeId,
            @Nullable String base,
            @Nullable String head) {
        /** @throws IllegalArgumentException when the version names no commit */
        public String reviewedHead() {
            if (head == null) throw new IllegalArgumentException("The reviewed version names no commit");
            return head;
        }
    }
}
