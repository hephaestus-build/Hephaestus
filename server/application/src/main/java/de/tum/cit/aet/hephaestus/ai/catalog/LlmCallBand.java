package de.tum.cit.aet.hephaestus.ai.catalog;

/** The priority of a model call: a call pool grants every waiting call of a band before any call of the next band. */
public enum LlmCallBand {
    /** A person waits for it. */
    INTERACTIVE,
    /** Work that a change or a request started. */
    BATCH,
    /** Scheduled work that nobody waits for. */
    BACKGROUND
}
