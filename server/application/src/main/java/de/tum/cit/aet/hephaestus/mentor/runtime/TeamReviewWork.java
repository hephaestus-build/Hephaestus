package de.tum.cit.aet.hephaestus.mentor.runtime;

/**
 * The work of one leased attempt of a project team's review request: prepare, read, the model's calls and the commit,
 * each in its own transaction. RV3b2's seal post implements it. While no bean implements it, the review runner claims no
 * team review, and the review pass ends each one at its deadline.
 */
public interface TeamReviewWork {
    /** Runs the attempt that {@code lease} holds, outside any transaction, and commits it once. */
    CommitResult run(TeamAttemptLease lease);
}
