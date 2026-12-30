package de.tum.cit.aet.hephaestus.mentor.integrations.slack.item;

import de.tum.cit.aet.hephaestus.work.activity.overview.dto.WorkCountDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

@Schema(
        name = "SlackInsights",
        description =
                "The threads that you can open and that match the filter. Each number of threads has the query that lists exactly those threads")
public record SlackInsightsDTO(
        @NonNull WorkCountDTO threads,

        @Nullable
        @Schema(
                description =
                        "Threads that are known to have no reply; absent if the filter asks for threads with one")
        WorkCountDTO unanswered,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "Messages of these threads that you can read")
        int messages,

        @NonNull Instant asOf,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description =
                        "False if Slack did not say in time whether you can read a channel. The numbers then leave out its threads")
        boolean complete,

        @NonNull @Schema(description = "The channels with a matching thread, by name")
        List<SlackChannelSummaryDTO> channels) {

    @Schema(name = "SlackChannelSummary")
    public record SlackChannelSummaryDTO(
            @NonNull String channelId,
            @NonNull WorkCountDTO threads,

            @Nullable @Schema(description = "Absent as in the total")
            WorkCountDTO unanswered,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            int messages,

            @NonNull Instant lastMessageAt) {}
}
