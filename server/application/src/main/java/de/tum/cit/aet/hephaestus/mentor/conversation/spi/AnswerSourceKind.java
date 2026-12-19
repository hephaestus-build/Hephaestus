package de.tum.cit.aet.hephaestus.mentor.conversation.spi;

import io.swagger.v3.oas.annotations.media.Schema;

/** What kind of source an answer read, in the person's terms. */
@Schema(name = "ConversationAnswerRefKind")
public enum AnswerSourceKind {
    /** The person's goal. */
    GOAL,
    /** A version of the person's work. */
    WORK_ITEM,
    /** An observation of a practice review. */
    OBSERVATION,
    /** Advice that Hephaestus gave the person. */
    ADVICE,
    /** A problem that a practice review found. */
    PROBLEM,
    /** A decision. */
    DECISION,
    /** A message. */
    MESSAGE,
}
