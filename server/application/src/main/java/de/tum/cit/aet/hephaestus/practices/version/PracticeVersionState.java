package de.tum.cit.aet.hephaestus.practices.version;

/** Where a version stands on its way into use. */
public enum PracticeVersionState {
    /** Saved. It can be tested, and nothing uses it. */
    DRAFT,
    /** It can be used. An admin published it, or it was in use before. */
    PUBLISHED,
    /** The current version of a practice that is not a draft. A stopped practice keeps its version in use. */
    IN_USE
}
