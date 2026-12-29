package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.mentor.board.BoardPost;

/**
 * What the board worker reports when it ends the attempt.
 */
public sealed interface Outcome {
    /** The runner refused; § 2.3 maps the refusal to the attempt's and the request's end. */
    record Failed(Refusal refusal) implements Outcome {}

    /** A board review that ends without a post. */
    record Reviewed(ReviewDecision decision) implements Outcome {}

    /** A board review's feedback, written in the transaction that settles the review. */
    record BoardReviewed(ReviewDecision decision, BoardPost post) implements Outcome {}
}
