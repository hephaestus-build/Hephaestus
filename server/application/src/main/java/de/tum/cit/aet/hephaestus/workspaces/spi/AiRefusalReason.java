package de.tum.cit.aet.hephaestus.workspaces.spi;

/** Why Hephaestus cannot answer a member in a conversation in this workspace. */
public enum AiRefusalReason {
    /** The member's personal data was erased, so Hephaestus does not process it. */
    PERSON_ERASED,
    /** The member chose No AI. */
    NO_AI,
    /** The member has made no AI choice, so nothing of their own scope runs until they choose. */
    CHOICE_REQUIRED,
    /** No ready model serves the member. */
    UNAVAILABLE
}
