package de.tum.cit.aet.hephaestus.mentor.spi;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * The practice page of the person whose sealed review the mentor decides: the mentor's second call writes that
 * person's private feedback there (ADR 0160, amendment of 2026-12-14, item 6). Its session reads only the person's own
 * results of the review, the page's support and the person's earlier feedback on the page. Nothing of it reaches the work
 * place's session, and nothing of the work place's session reaches it.
 */
public interface PracticePageCompositions {
    /**
     * The session for the person's practice page, or empty when the review recorded nothing for them that the page could
     * carry: no admitted result of theirs that did not meet its practice, or a sealed job that no longer holds the
     * admission that the review names. The points that the person answered before the session's cutoff are left out, as
     * the work place's session leaves them out.
     *
     * <p>It is also empty when the review has a result about somebody else and its model is not within the person's AI
     * choice. The person's earlier results and feedback then go to no model that they did not choose (ADR 0160, amendment
     * of 2026-12-23).
     */
    Optional<Session> prompt(SealedReviewRef review, long accountId);

    /**
     * Checks one tool call against the prompt that it answered. A checked answer is a draft for each practice it
     * decided, which only a commit admits: nothing is stored. A tool that the prompt does not offer, or an answer that
     * breaks a rule of a practice-page card, is refused whole.
     */
    WorkPlaceCompositions.Check call(
            SealedReviewRef review, long accountId, Prompt prompt, String tool, String arguments);

    /**
     * Whether a prompt of the review may still be sent, and whether feedback composed from it may still be committed:
     * the sealed job's receipt, on which the prompt's read indexed every copy, is still held and names no person erased
     * since. It needs no work-place handoff, because the session reads none: a review with no copy on the work still
     * writes the page. It runs in the caller's transaction, which holds the person-data copy fence, so an erasure that
     * starts after it waits for that transaction.
     */
    boolean vouches(SealedReviewRef review);

    /**
     * Whether a prompt of the review may leave for its model now: it still {@link #vouches}, and the condition on the
     * person's AI choice under which {@link #prompt} built it still holds. The caller holds the account's fence, so the
     * choice cannot change before the send.
     */
    boolean maySend(SealedReviewRef review, long accountId);

    /** What the practice page offers the mentor's page call. */
    sealed interface Session {
        /** A session to call the model with. */
        record Open(Prompt prompt) implements Session {}

        /** The page has nothing new to say about any unmet practice: no model is called, and these withheld drafts record it. */
        record Quiet(List<FeedbackDraft> drafts) implements Session {
            public Quiet {
                drafts = List.copyOf(drafts);
            }
        }
    }

    /**
     * One session: the system and input text and the one tool that the model may call.
     *
     * @param answerCutoff the database time before which an answer leaves its point out; the check reads the same
     */
    record Prompt(
            String system,
            String input,
            String toolName,
            String toolDescription,
            String toolParameters,
            Instant answerCutoff)
            implements ReviewModelCalls.Prompt {
        @Override
        public ReviewModelCalls.Session session() {
            return ReviewModelCalls.Session.PRACTICE_PAGE;
        }
    }
}
