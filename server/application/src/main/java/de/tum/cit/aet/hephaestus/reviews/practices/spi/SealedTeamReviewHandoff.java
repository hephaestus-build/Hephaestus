package de.tum.cit.aet.hephaestus.reviews.practices.spi;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * The team mentor's side of a team review's seal (ADR 0165), in the seal's transaction, which holds the copy fence
 * shared. The seal locks the team's members before the submitted version, then writes the review's one
 * {@code REVIEW_SEALED} event for the team. Whether team work may reach a model is the workspace's course rule (ADR
 * 0165 § Update — 2026-11-27, open points), not a member's AI choice. It calls no provider.
 */
public interface SealedTeamReviewHandoff {
    /**
     * The accounts of the team's current members, held until the seal commits. The locks are taken in this order: the
     * workspace {@code FOR SHARE}, the team {@code FOR KEY SHARE}, the member rows, then the team {@code FOR SHARE}. An
     * inactive workspace, and a removed, unknown or foreign team, has no member. MANDATORY.
     */
    List<Long> lockMembers(long workspaceId, UUID teamId);

    /** MANDATORY: in the seal's transaction, after {@link #lockMembers} for the same team. */
    TeamAdmission admitTeam(SealedTeamReview sealed);

    /** The IDs that the event carries: no text and no person. */
    record SealedTeamReview(
            long workspaceId, UUID reviewId, UUID jobId, UUID teamId, String admissionDigest, Instant sealedAt) {}

    sealed interface TeamAdmission {
        /** The event is written, or this same seal wrote it before. */
        record Admitted(UUID eventId) implements TeamAdmission {}

        /** The review's event exists for another team, job or admission. Nothing is written. */
        record Mismatched() implements TeamAdmission {}
    }
}
