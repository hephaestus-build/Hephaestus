package de.tum.cit.aet.hephaestus.work.activity.overview.dto;

import de.tum.cit.aet.hephaestus.work.activity.overview.ActivityKind;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserInfoDTO;
import de.tum.cit.aet.hephaestus.work.spi.ActivityOutcomes.ActivityOutcomeDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

@Schema(description = "The activity on one pull request or issue in a time range")
public record ActivityWorkDTO(
        @NonNull
        @Schema(
                description = "Identifier of the group: work:<id of the pull request or issue>, or event:<id of the"
                        + " activity> for activity whose pull request or issue is not known")
        String id,

        @Nullable
        @Schema(
                description = "The pull request or issue; null when it, or the review or comment the activity was,"
                        + " is no longer known or was deleted upstream")
        WorkItemDTO work,

        @NonNull @Schema(description = "Each kind of activity that happened on it, in a fixed order of kinds")
        List<ActivityActionDTO> actions,

        @NonNull @Schema(description = "When the latest of this activity happened")
        Instant lastOccurredAt,

        @NonNull @Schema(description = "Everyone this activity counts for, by name")
        List<UserInfoDTO> people,

        @NonNull
        @Schema(description = "The latest 20 occurrences, newest first. The action counts include older occurrences.")
        List<ActivityOccurrenceDTO> occurrences,

        @Nullable @Schema(description = "The work item the reader may open")
        String itemId,

        @NonNull @Schema(description = "Whether the reader can open a related item")
        Boolean hasLinkedWork,

        @Nullable @Schema(description = "The reader's latest visible review of this item")
        ActivityOutcomeDTO outcome) {
    public record ActivityOccurrenceDTO(
            @NonNull ActivityKind kind,
            @NonNull Instant occurredAt,

            @NonNull @Schema(description = "The person credited in this activity, who can differ from the operator")
            Long actorId,

            @Nullable String url,

            @Nullable
            @Schema(description = "Who merged or closed it; null when the provider did not say, or for another kind")
            UserInfoDTO actedBy) {
        public ActivityOccurrenceDTO(ActivityKind kind, Instant occurredAt, Long actorId) {
            this(kind, occurredAt, actorId, null, null);
        }
    }
}
