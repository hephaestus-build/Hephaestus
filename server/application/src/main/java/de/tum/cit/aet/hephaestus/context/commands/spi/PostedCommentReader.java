package de.tum.cit.aet.hephaestus.context.commands.spi;

import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/** What a writer of comments reads from the provider before or after a write. No method here changes anything. */
public interface PostedCommentReader {
    /**
     * Reads the work's head from the provider, not from this server's copy, which can miss a push: an event still
     * waiting in the inbox, or one lost during a restart. A send asks once, before it writes a package.
     */
    LiveHead liveHead(CommentTarget target);

    @Nullable
    List<CopyReceipt> findPosted(CommentTarget target, CommentBatch publication);

    /** Checks whether the recorded comment carries the marker of an earlier edit, without writing to the provider. */
    default @Nullable CopyReceipt confirmEarlierComment(CommentTarget target, CopyReceipt address, String marker) {
        return null;
    }

    /**
     * The present text of one comment of Hephaestus; empty when the comment is gone.
     *
     * @throws FeedbackDeliveryException when a read proved neither
     */
    default Optional<String> words(CommentTarget target, CopyReceipt copy) {
        throw new UnsupportedOperationException();
    }
}
