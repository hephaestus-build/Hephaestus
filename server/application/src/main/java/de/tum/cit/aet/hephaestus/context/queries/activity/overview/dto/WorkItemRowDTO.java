package de.tum.cit.aet.hephaestus.context.queries.activity.overview.dto;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

@Schema(name = "WorkItemRow", description = "One item of work with the facts its tool shows in a list")
public record WorkItemRowDTO(
        @NonNull String id,

        @NonNull
        @Schema(description = "The type of the work: its tool and the tool's name, such as `github.pull_request`")
        String type,

        ProviderReference.@NonNull Visible reference,

        @Nullable @Schema(description = "The one status of the item, as its tool lists it; absent if its type has none")
        String status,

        @NonNull
        @Schema(description = "The author, assignees and requested reviewers. A person you cannot see is left out")
        List<WorkPersonDTO> people,

        @Nullable Instant openedAt,

        @Nullable
        @Schema(
                description =
                        "When the tool last recorded a change. For activity, when the latest event of the query was")
        Instant lastEventAt,

        @Nullable @Schema(description = "What that change was, where the tool told it")
        String lastEventKind,

        @Nullable
        @Schema(
                description =
                        "Since when the item waits for the reader; absent if it does not, or if that is not known."
                                + " In GitHub and GitLab: when the reader's own review was requested, while it is open."
                                + " That it waits for somebody else is only in the item")
        Instant waitingSince,

        @Nullable
        @Schema(
                description =
                        "With `role=team-reviewer`, the names of your teams that are asked for a review; absent otherwise. A team that you may not see in this workspace is left out, so the list can be empty")
        List<String> requestedTeams) {
    /** The same row in a list of activity, with the latest event that the question selects. */
    public WorkItemRowDTO withLast(Instant at, String event) {
        return new WorkItemRowDTO(
                id, type, reference, status, people, openedAt, at, event, waitingSince, requestedTeams);
    }

    public WorkItemRowDTO withRequestedTeams(List<String> teams) {
        return new WorkItemRowDTO(
                id, type, reference, status, people, openedAt, lastEventAt, lastEventKind, waitingSince, teams);
    }

    @Schema(name = "WorkPerson")
    public record WorkPersonDTO(
            @NonNull PersonRefDTO person,

            @NonNull @Schema(allowableValues = {"author", "assignee", "reviewer"})
            String role) {}

    @Schema(name = "PersonRef", description = "A pointer to a person of this workspace")
    public record PersonRefDTO(
            @NonNull @Schema(description = "Key of the person, as the list of people gives it")
            String key,

            @NonNull String name,

            @Nullable String avatarUrl,

            @Schema(description = "The account that did this work")
            ProviderReference.@NonNull Visible account) {}
}
