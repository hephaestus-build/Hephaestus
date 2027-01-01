package de.tum.cit.aet.hephaestus.context.queries.activity.overview.dto;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

@Schema(name = "WorkOverview", description = "The work of a period in each tool that you can read here")
public record WorkOverviewDTO(
        @NonNull Instant asOf,

        @NonNull @Schema(description = "First UTC day of the period")
        LocalDate from,

        @NonNull @Schema(description = "The UTC day after the last day of the period")
        LocalDate to,

        @NonNull
        @Schema(description = "In the order of the list of tools. A tool in which you can read nothing is absent")
        List<WorkOverviewToolDTO> tools,

        @NonNull @Schema(description = "Pass unchanged to the list of work items to read on after `items`")
        String query,

        @NonNull @Schema(description = "The work with activity in the period, latest first")
        CursorPageDTO<WorkItemRowDTO> items) {
    public WorkOverviewDTO {
        tools = List.copyOf(tools);
    }

    @Schema(name = "WorkOverviewTool")
    public record WorkOverviewToolDTO(
            @NonNull IntegrationKind tool,

            @Schema(
                    requiredMode = RequiredMode.REQUIRED,
                    description =
                            "False if the activity of the tool could not be read in full. Its counts then have no number")
            boolean complete,

            @Nullable
            @Schema(
                    description =
                            "False if older work of a place that you can read is not stored for the whole period, so a count can be too low. Absent if the tool cannot say it")
            Boolean historyComplete,

            @NonNull
            @Schema(
                    description =
                            "One for each activity and type, in the order in which the tool declares its activities")
            List<WorkOverviewCountDTO> counts,

            @NonNull
            @Schema(description = "Work that is open now, whatever the period, for each type that has a status")
            List<WorkOverviewOpenDTO> open) {
        public WorkOverviewToolDTO {
            counts = List.copyOf(counts);
            open = List.copyOf(open);
        }
    }

    /** Why a count has no number. */
    public enum Missing {
        /** The tool has no read of its activity. */
        UNAVAILABLE,
        /** A connection of the tool did not answer in full. */
        INCOMPLETE,
        /** Such work is nowhere that the reader can read. */
        NO_ACCESS
    }

    public enum BucketSize {
        DAY,
        WEEK
    }

    @Schema(
            name = "WorkOverviewCount",
            description =
                    "The items of one type on which one activity happened in the period. An item counts once, also if it happened twice")
    public record WorkOverviewCountDTO(
            @NonNull @Schema(description = "The type and the activity in lower case; it does not change")
            String key,

            @NonNull @Schema(description = "The type of the work, such as `github.pull_request`")
            String type,

            @NonNull @Schema(description = "The measure of the activity, as the list of tools gives it")
            String activity,

            @Nullable
            @Schema(
                    description =
                            "Absent if this work can be nowhere that you can read, or if the tool did not answer in full. That is not zero")
            Integer total,

            @Nullable
            @Schema(
                    description =
                            "Why `total` is absent, and absent with a total. `UNAVAILABLE`: the activity of this tool cannot be read. `INCOMPLETE`: a connection did not answer in full. `NO_ACCESS`: such work is nowhere that you can read")
            Missing missing,

            @Nullable
            @Schema(
                    description =
                            "The same for the period of equal length before. Absent means not known, never zero: `total` is absent, or older work of a place that you can read is not imported yet, or the tool cannot say how far back its history goes")
            Integer before,

            @NonNull @Schema(description = "A day for a period of at most 92 days, otherwise a week from Monday")
            BucketSize bucket,

            @Nullable
            @Schema(
                    description =
                            "Every bucket of the period, the first one first, also one without work. An item counts in each bucket in which the activity happened. Absent where `total` is absent")
            List<WorkOverviewBucketDTO> buckets,

            @NonNull @Schema(description = "Pass unchanged to the list of work items to get exactly the counted items")
            String query) {
        public WorkOverviewCountDTO {
            if (buckets != null) buckets = List.copyOf(buckets);
        }
    }

    @Schema(name = "WorkOverviewBucket")
    public record WorkOverviewBucketDTO(
            @NonNull
            @Schema(description = "The UTC day, or the Monday of the week. The first week can begin before the period")
            LocalDate start,

            @NonNull Integer count) {}

    @Schema(name = "WorkOverviewOpen")
    public record WorkOverviewOpenDTO(
            @NonNull String type,

            @Nullable @Schema(description = "Absent if this work can be nowhere that you can read. That is not zero")
            Integer total,

            @NonNull @Schema(description = "Each status that has open work")
            List<WorkOverviewStatusDTO> statuses) {
        public WorkOverviewOpenDTO {
            statuses = List.copyOf(statuses);
        }
    }

    @Schema(name = "WorkOverviewStatus")
    public record WorkOverviewStatusDTO(
            @NonNull String status,
            @NonNull Integer count,

            @NonNull @Schema(description = "Pass unchanged to the list of work items to get the items of this status")
            String query,

            @Nullable @Schema(description = "When the oldest item of the status was opened; absent for a person")
            Instant oldest) {}
}
