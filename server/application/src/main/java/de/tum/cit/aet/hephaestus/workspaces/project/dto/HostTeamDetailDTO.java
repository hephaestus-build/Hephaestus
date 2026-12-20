package de.tum.cit.aet.hephaestus.workspaces.project.dto;

import de.tum.cit.aet.hephaestus.platform.web.MentoringCopy;
import de.tum.cit.aet.hephaestus.workspaces.project.spi.TeamWorkReads.LatestReview;
import de.tum.cit.aet.hephaestus.workspaces.project.spi.TeamWorkReads.TeamItem;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

@Schema(description = "A team project that an editor host's session acts for, with the team's items")
public record HostTeamDetailDTO(
        @NonNull UUID teamId,
        @NonNull String teamName,
        @NonNull String workspaceSlug,
        @NonNull String workspaceName,

        @Schema(description = "The team's items that have a version to read, the item with the newest submission first")
        @NonNull
        List<HostTeamItemDTO> items) {

    /** The most items that get their latest review in one read: the first ones, those submitted most recently. */
    public static final int REVIEWED_ITEMS = 50;

    /** A team item, with its newest version that can still be read. */
    public record HostTeamItemDTO(
            @Schema(requiredMode = RequiredMode.REQUIRED) long itemId,
            @NonNull String kind,
            @Nullable String title,
            @NonNull UUID newestVersionId,
            @Schema(requiredMode = RequiredMode.REQUIRED) int newestSequence,
            @NonNull Instant newestSubmittedAt,

            @Schema(
                    description = "The review asked for last on the highest version of the item that has a review"
                            + " that the member may read. A later review of a lower version does not replace it."
                            + " Absent while the item has no such review, and on each item after the first "
                            + REVIEWED_ITEMS
                            + ".")
            @Nullable
            HostReviewSummaryDTO latestReview) {

        /** @param review the latest review of the item that the member may read */
        public static HostTeamItemDTO from(TeamItem item, @Nullable LatestReview review) {
            return new HostTeamItemDTO(
                    item.itemId(),
                    item.kind(),
                    item.title(),
                    item.newestVersionId(),
                    item.newestSequence(),
                    item.newestSubmittedAt(),
                    review == null ? null : HostReviewSummaryDTO.from(review));
        }
    }

    /** A review as a host lists it. A host reads its observations with the review read. */
    public record HostReviewSummaryDTO(
            @NonNull UUID reviewId,
            @NonNull UUID versionId,

            @Schema(
                    requiredMode = RequiredMode.REQUIRED,
                    description = "The number of the reviewed version in its item")
            int sequence,

            @NonNull String statusText,

            @Schema(
                    requiredMode = RequiredMode.REQUIRED,
                    description = "False once the reviewed version has ended: the review read shows no observation.")
            boolean evidenceAvailable,

            @NonNull Instant requestedAt) {

        static HostReviewSummaryDTO from(LatestReview review) {
            return new HostReviewSummaryDTO(
                    review.reviewId(),
                    review.versionId(),
                    review.sequence(),
                    MentoringCopy.text("host.review.status."
                            + review.status().toLowerCase(Locale.ROOT).replace('_', '-')),
                    review.evidenceAvailable(),
                    review.requestedAt());
        }
    }
}
