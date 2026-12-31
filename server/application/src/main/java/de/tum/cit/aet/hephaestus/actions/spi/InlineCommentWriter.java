package de.tum.cit.aet.hephaestus.actions.spi;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.slf4j.LoggerFactory;
import org.slf4j.event.Level;

/** Posts a package of comments, and changes the ones that Hephaestus posted. */
public interface InlineCommentWriter extends PostedComments {
    IntegrationKind kind();

    /**
     * Reads the work's head from the provider, not from this server's copy, which can miss a push: an event still
     * waiting in the inbox, or one lost during a restart. A send asks once, before it writes a package.
     */
    LiveHead liveHead(CommentTarget target);

    CopyWriteResult postPackage(CommentTarget target, CommentBatch publication, CopyWriteFence fence);

    /** One event for the whole package, even when it contains many copies. */
    static CopyWriteResult notSent(
            InlineCommentWriter writer,
            CommentTarget target,
            CommentBatch publication,
            CopyNotSentReason reason,
            Level level) {
        LoggerFactory.getLogger(writer.getClass())
                .atLevel(level)
                .addKeyValue("event.name", "feedback.package.not_sent")
                .addKeyValue("integration.kind", writer.kind().name())
                .addKeyValue("workspace.id", target.item().workspaceId())
                .addKeyValue("item.id", target.item().itemId())
                .addKeyValue("feedback.reason", reason.name())
                .log("Feedback package was not sent");
        return publication.notSent(reason);
    }

    @Nullable
    List<CopyReceipt> findPosted(CommentTarget target, CommentBatch publication);
}
