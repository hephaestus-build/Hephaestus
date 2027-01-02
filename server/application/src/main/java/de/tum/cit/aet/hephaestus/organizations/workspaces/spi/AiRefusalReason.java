package de.tum.cit.aet.hephaestus.organizations.workspaces.spi;

/** Why Hephaestus cannot answer a member in a conversation in this workspace. */
public enum AiRefusalReason {
    /** The member's personal data was erased, so Hephaestus does not process it. */
    PERSON_ERASED,
    /** The member chose No AI. */
    NO_AI,
    /** The member has made no AI choice, so nothing of their own scope runs until they choose. */
    CHOICE_REQUIRED,
    /** An instance admin stopped the work of the whole instance. */
    PAUSED,
    /** An admin turned private conversations off, for the workspace or for the organization. */
    OFF,
    /** No ready model serves the member. */
    UNAVAILABLE
}
