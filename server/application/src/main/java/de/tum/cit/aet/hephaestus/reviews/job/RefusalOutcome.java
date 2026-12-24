package de.tum.cit.aet.hephaestus.reviews.job;

import org.springframework.modulith.NamedInterface;

@NamedInterface(name = "jobs", propagate = false)
public enum RefusalOutcome {
    /**
     * The captured evidence exceeded the sandbox's byte budget. "Workspace" here is the sandbox's working directory,
     * not the tenant.
     */
    WORKSPACE_REFUSED,
    /** No attempt writes it any more. Rows that an earlier release refused keep it, and settlement still reads it. */
    INSUFFICIENT_EVIDENCE,
    /** Every attempt of an admitted review ended before it confirmed a decision for each destination. */
    COMPOSITION_UNCONFIRMED,
    /** The model provider answered none of the review's calls, or limited their rate, until the review's bound passed. */
    PROVIDER_UNAVAILABLE,
    /** The review may no longer go on, and a boundary refused it (ADR 0134). It names no cause, because some are private. */
    AUTHORITY_CHANGED,
    /** The workspace turned practices off while the review ran, and a boundary refused it. */
    PRACTICES_DISABLED,
    /** The workspace turned the team mentor off while a review of team work ran, and a boundary refused it. */
    TEAM_AI_NOT_PERMITTED
}
