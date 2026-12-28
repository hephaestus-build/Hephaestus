package de.tum.cit.aet.hephaestus.mentor.runtime;

/**
 * The work of one leased attempt of a project board's review request: prepare, read, the model's calls and the commit,
 * each in its own transaction. RV3b2's seal post implements it. While no bean implements it, the review runner claims no
 * board review, and the review pass ends each one at its deadline.
 */
public interface BoardReviewWork {
    /** Runs the attempt that {@code lease} holds, outside any transaction, and commits it once. */
    CommitResult run(BoardAttemptLease lease);
}
