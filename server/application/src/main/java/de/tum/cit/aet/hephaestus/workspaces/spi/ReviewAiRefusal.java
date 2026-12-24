package de.tum.cit.aet.hephaestus.workspaces.spi;

/** Why no model may review one member's work in a workspace now. Only that member reads which one it is. */
public enum ReviewAiRefusal {
    /** The member's personal data was erased, so Hephaestus does not process it. */
    PERSON_ERASED,
    /** The member chose No AI. */
    NO_AI,
    /** The member chose In-house, and the workspace has a ready review model, but none that is declared In-house. */
    IN_HOUSE_ONLY,
    /** The workspace has no ready review model for the member, whatever they choose. */
    UNAVAILABLE
}
