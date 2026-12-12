package de.tum.cit.aet.hephaestus.mentor.spi;

import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Sets and clears a person's vote on one of the mentor's answers to them (B41). Each call runs in its own transaction
 * and records only for the answer's own person, while their access holds. Setting the stored vote again and clearing
 * when there is none change nothing and return the stored vote. Every refusal is {@link VoteOutcome.Unavailable}; the
 * reason goes to the server log as a code with ids. An authority guard that a writer holds through every read gives
 * {@link VoteOutcome.Busy}, which is no refusal. No bean means no vote buttons.
 */
public interface AnswerVotes {
    /** A Slack button: the voter, binding and audience come from the signed interaction, as at intake. */
    VoteOutcome setFromSlack(UUID answerId, VerifiedActor voter, Binding binding, Audience audience, AnswerVote vote);

    VoteOutcome clearFromSlack(UUID answerId, VerifiedActor voter, Binding binding, Audience audience);

    /** The app: {@code mount} is null for the person's own conversation, else the workspace of the workspace route. */
    VoteOutcome setFromApp(UUID answerId, long verifiedAccountId, @Nullable Long mount, AnswerVote vote);

    VoteOutcome clearFromApp(UUID answerId, long verifiedAccountId, @Nullable Long mount);
}
