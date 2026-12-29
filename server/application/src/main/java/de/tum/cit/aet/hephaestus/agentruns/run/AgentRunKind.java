package de.tum.cit.aet.hephaestus.agentruns.run;

import org.springframework.modulith.NamedInterface;

/** What a run drives. A stored kind can outlive its handler or precede its first writer. */
@NamedInterface(name = "runs", propagate = false)
public enum AgentRunKind {
    /** Checks the captured work against its practices and writes feedback. */
    REVIEW,
    /** A turn that answers one question in a conversation ({@code TurnRunKind}); its subject is the conversation. */
    TURN,
    /** A tool-free draft of an instance product feedback report. */
    DRAFT_REPORT,
    /** An answer to a question in a Mentor place. */
    ANSWER,
    /** Feedback on a review. */
    FEEDBACK;

    /** Work that shares the conversation runner and its capacity. */
    public boolean conversation() {
        return this == TURN;
    }
}
