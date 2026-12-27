package de.tum.cit.aet.hephaestus.delivery.spi;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.Capability;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.CapabilityImplementation;
import de.tum.cit.aet.hephaestus.work.spi.LiveHead;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.slf4j.LoggerFactory;
import org.slf4j.event.Level;

public interface InlineCommentWriter extends CapabilityImplementation {
    @Override
    default Capability capability() {
        return Capability.INLINE_FEEDBACK;
    }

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

    List<CopyUpdateReceipt> retract(CommentTarget target, List<CopyReceipt> copies);

    /**
     * Deletes these comments of Hephaestus, the summary too. A deleted comment is {@code GONE}, also when it was gone
     * before. {@code UNSUPPORTED} means that the provider cannot delete it, as for the text of a submitted GitHub review.
     */
    List<CopyUpdateReceipt> delete(CommentTarget target, List<CopyReceipt> copies);

    /** Writes each retracted note's words back into the same provider note. Never posts another note. */
    List<CopyUpdateReceipt> restore(CommentTarget target, List<RetractedNote> notes);

    /** Changes the words of an owned note in place. The previous delivery key must still be present. */
    List<CopyUpdateReceipt> editOwn(CommentTarget target, List<OwnedEdit> notes);

    record OwnedEdit(CopyReceipt copy, String previousWriteKey, InlineComment note) {}

    record RetractedNote(CopyReceipt copy, InlineComment note) {}
}
