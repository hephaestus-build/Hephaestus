package de.tum.cit.aet.hephaestus.work.activity.overview.dto;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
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

        @Nullable @Schema(description = "Key of the place that holds the item, as the list of places gives it")
        String placeKey,

        @Nullable @Schema(description = "The one status of the item, as its tool lists it; absent if its type has none")
        String status,

        @NonNull List<WorkLabelDTO> labels,

        @Nullable @Schema(description = "Absent if the tool did not report a count")
        Integer commentCount,

        @Nullable String sourceBranch,

        @Nullable String targetBranch,

        @Nullable @Schema(description = "Title of the milestone")
        String milestone,

        @NonNull
        @Schema(description = "The author, assignees and requested reviewers. A person you cannot see is left out")
        List<WorkPersonDTO> people,

        @Nullable Instant openedAt,

        @Nullable Instant closedAt,

        @Nullable Instant mergedAt,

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
                        "When the reader's own review was requested; absent if it is not, or if no time is stored."
                                + " The time of a request to somebody else is only in the item")
        Instant reviewRequestedAt) {
    /** The same row in a list of activity, with the latest event that the question selects. */
    public WorkItemRowDTO withLast(Instant at, String event) {
        return new WorkItemRowDTO(
                id,
                type,
                reference,
                placeKey,
                status,
                labels,
                commentCount,
                sourceBranch,
                targetBranch,
                milestone,
                people,
                openedAt,
                closedAt,
                mergedAt,
                at,
                event,
                reviewRequestedAt);
    }

    @Schema(name = "WorkLabel")
    public record WorkLabelDTO(
            @NonNull String name, @Nullable String color) {}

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
