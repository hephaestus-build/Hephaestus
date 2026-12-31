package de.tum.cit.aet.hephaestus.actions.spi;

import java.util.List;
import java.util.Optional;
import java.util.function.UnaryOperator;
import org.jspecify.annotations.Nullable;

/** The comments of Hephaestus that a tool already shows. */
public interface PostedComments {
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
