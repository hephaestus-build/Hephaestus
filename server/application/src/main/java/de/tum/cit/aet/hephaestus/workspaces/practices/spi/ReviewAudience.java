package de.tum.cit.aet.hephaestus.workspaces.practices.spi;

import io.swagger.v3.oas.annotations.media.Schema;

/** Who reads a review (ADR 0167 decision 3). The server sets it once, when it creates the review. */
// ReviewAudienceDTO is the audience; this enum is its kind.
@Schema(name = "ReviewAudienceKind")
public enum ReviewAudience {
    /** The workspace admins and owners, as for a scan. */
    OPERATIONAL,
    /** The current members of one team project. */
    TEAM,
    /** The readers of one person's work. */
    PERSONAL
}
