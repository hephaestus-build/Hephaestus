package de.tum.cit.aet.hephaestus.work.activity.overview.dto;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference.Visible;
import de.tum.cit.aet.hephaestus.work.activity.overview.ActivityKind;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserInfoDTO;
import de.tum.cit.aet.hephaestus.work.spi.ActivityOutcomes.ActivityOutcomeDTO;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.SourceActivityReader.Entry;
import de.tum.cit.aet.hephaestus.work.spi.SourceOccurrenceDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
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
    // The author receives credit even when someone else merged or closed the work.
    private static @Nullable Visible actor(ActivityOccurrenceDTO event, Map<Long, Visible> credited) {
        return switch (event.kind()) {
            case PULL_REQUEST_MERGED, PULL_REQUEST_CLOSED, ISSUE_CLOSED ->
                event.actedBy() != null && event.actedBy().reference() instanceof Visible person ? person : null;
            default -> credited.get(event.actorId());
        };
    }

    public Entry entry(ItemRef item) {
        var actors = new HashMap<Long, Visible>();
        for (var actor : people) if (actor.reference() instanceof Visible person) actors.put(actor.id(), person);
        var author = Objects.requireNonNull(work).author();
        return new Entry(
                item,
                author != null && author.reference() instanceof Visible person ? person : null,
                occurrences.stream()
                        .map(event -> new SourceOccurrenceDTO(
                                event.kind().name(),
                                event.occurredAt(),
                                actor(event, actors),
                                null,
                                null,
                                null,
                                null,
                                null,
                                event.url()))
                        .toList(),
                actions.stream()
                        .collect(Collectors.toMap(action -> action.kind().name(), action -> action.count())));
    }

    public ActivityWorkDTO withOutcome(@Nullable ActivityOutcomeDTO review) {
        return new ActivityWorkDTO(
                id, work, actions, lastOccurredAt, people, occurrences, itemId, hasLinkedWork, review);
    }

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
