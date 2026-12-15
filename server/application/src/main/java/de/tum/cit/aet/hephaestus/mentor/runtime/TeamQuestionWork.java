package de.tum.cit.aet.hephaestus.mentor.runtime;

/**
 * The work of one leased attempt of a member's question in a team review's discussion: prepare, read, the model's
 * calls and the commit, each in its own transaction. {@link MentorReviewRunner} claims the attempts in a team's slot.
 */
public interface TeamQuestionWork {
    /** Runs the attempt that {@code lease} holds, outside any transaction, and commits it once. */
    CommitResult run(TeamAttemptLease lease);
}
