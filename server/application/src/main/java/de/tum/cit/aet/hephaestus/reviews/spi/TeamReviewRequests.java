package de.tum.cit.aet.hephaestus.reviews.spi;

import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * A current member of a project team asks for a review of a version that the team submitted, under the review setup
 * that staff offered the team (ADR 0165, ADR 0167 decision 1). The app route and a host route call it.
 */
public interface TeamReviewRequests {

    /**
     * Starts the review of the version, or returns the review that the version already has under the team's setup and
     * its practices' current versions. Every member's request of one version gets the same review; a review that
     * failed or stopped partway can be asked for again. Call it outside a transaction: the review pins its item outside
     * one.
     *
     * <p>A refusal carries its status: an {@link org.springframework.web.ErrorResponseException}, or the database's
     * refusal of a team that was removed meanwhile (409, through the error advice). The workspace's state is not
     * checked here: an inactive workspace answers 409 from the review's own admission, and a caller that needs 404
     * checks it first. Everything that the caller may not see answers 404 with one body: the account is not an active
     * current member of the team, the version is unknown or of another team, or the team's setup is not
     * {@code expectedSetupId}. Without {@code expectedSetupId}, a member whose team has no setup gets a 404 that says
     * so. A withdrawn or expired version answers 422, and so does a workspace whose team AI rule lets no model read
     * team work; the requester's quota and the workspace budget answer 429.
     *
     * @param expectedSetupId the setup the caller saw; {@code null} takes the team's current setup
     * @return the review id
     */
    UUID request(long workspaceId, UUID teamId, long accountId, UUID versionId, @Nullable UUID expectedSetupId);
}
