package de.tum.cit.aet.hephaestus.actions.spi;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import java.util.List;
import java.util.Optional;
import java.util.function.UnaryOperator;
import org.jspecify.annotations.Nullable;
import org.slf4j.LoggerFactory;
import org.slf4j.event.Level;

public interface InlineCommentWriter {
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

    List<CopyUpdateReceipt> retract(CommentTarget target, List<CopyReceipt> copies);

    /** Checks whether the recorded comment carries the marker of an earlier edit, without writing to the provider. */
    default @Nullable CopyReceipt confirmEarlierComment(CommentTarget target, CopyReceipt address, String marker) {
        return null;
    }

    /**
     * Writes new text into these comments of Hephaestus, the summary too. A comment of another account stays as it is.
     *
     * @param words gives the whole new text of a comment from its present one
     */
    default List<CopyUpdateReceipt> changeWords(
            CommentTarget target, List<CopyReceipt> copies, UnaryOperator<String> words) {
        throw new UnsupportedOperationException();
    }

    /**
     * The present text of one comment of Hephaestus; empty when the comment is gone.
     *
     * @throws FeedbackDeliveryException when a read proved neither
     */
    default Optional<String> words(CommentTarget target, CopyReceipt copy) {
        throw new UnsupportedOperationException();
    }

    static Optional<String> wordsOf(@Nullable String found, CopyUpdateReceipt read) {
        if (found != null) return Optional.of(found);
        if (read.kind() == CopyUpdateKind.GONE) return Optional.empty();
        throw new FeedbackDeliveryException("The comment was not read");
    }

    /**
     * Deletes these comments of Hephaestus, the summary too. A deleted comment is {@code GONE}, also when it was gone
     * before. {@code UNSUPPORTED} means that the provider cannot delete it, as for the text of a submitted GitHub review.
     */
    List<CopyUpdateReceipt> delete(CommentTarget target, List<CopyReceipt> copies);
}
