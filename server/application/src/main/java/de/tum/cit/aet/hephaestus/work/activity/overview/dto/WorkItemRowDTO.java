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

        @NonNull @Schema(description = "The stored kind of the item")
        String kind,

        @NonNull @Schema(description = "The tool that holds the item")
        String tool,

        ProviderReference.@NonNull Visible reference,

        @Nullable @Schema(description = "Key of the place that holds the item, as the list of places gives it")
        String place,

        @Nullable
        @Schema(description = "The tool's own state code in lower case; absent for a thread, document or board")
        String state,

        @Nullable @Schema(description = "Absent for an issue")
        Boolean draft,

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

        @Nullable @Schema(description = "When the tool last recorded a change of the item")
        Instant lastEventAt,

        @Nullable @Schema(description = "What that change was, where the tool told it")
        String lastEventKind,

        @Nullable
        @Schema(
                description =
                        "The earliest open review request with a stored time; absent if none is open or no time is stored")
        Instant reviewRequestedAt) {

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
