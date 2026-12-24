package de.tum.cit.aet.hephaestus.workspaces.spi;

/**
 * Why Hephaestus answers one member nothing in a workspace. Each surface words the reason for the member.
 * {@link ReviewAiRefusal} has the reasons of a practice review.
 */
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
