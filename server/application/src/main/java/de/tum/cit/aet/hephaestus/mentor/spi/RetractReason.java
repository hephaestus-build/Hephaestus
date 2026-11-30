package de.tum.cit.aet.hephaestus.mentor.spi;

/** Why the mentor removes one of its posts. */
public enum RetractReason {
    /** The question was deleted. A reply older than the transport's age limit stays. */
    QUESTION_DELETED,
    /** The person's data is erased. There is no age limit. */
    ERASURE
}
