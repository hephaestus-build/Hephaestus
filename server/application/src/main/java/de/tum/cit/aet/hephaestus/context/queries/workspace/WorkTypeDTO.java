package de.tum.cit.aet.hephaestus.context.queries.workspace;

import de.tum.cit.aet.hephaestus.context.connections.integrations.StateUse;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Words;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

@Schema(name = "WorkType", description = "One type of work as its tool has it")
public record WorkTypeDTO(
        @NonNull
        @Schema(
                description = "The kind of the item, with its tool in front. Addresses and filters use it",
                example = "gitlab.merge_request")
        String kind,

        @NonNull WorkNounDTO name,

        @NonNull
        @Schema(description = "In the tool's order. An item is in at most one; empty if the type has only activity")
        List<WorkStatusDTO> statuses,

        @NonNull List<WorkEventDTO> events,

        @Schema(description = "The kind of work a practice selects across tools") @Nullable
        String practiceKind) {

    @Schema(name = "WorkStatus")
    public record WorkStatusDTO(
            @NonNull String code,
            @NonNull String label,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "Whether such work is not finished")
            boolean open,

            @Schema(description = "Which people of the item have the next step; absent if it waits for nobody")
            StateUse.@Nullable WaitsFor waitsFor) {
        static WorkStatusDTO from(StateUse status) {
            return new WorkStatusDTO(status.state(), status.label(), status.open(), status.waitsFor());
        }
    }

    public record WorkNounDTO(@NonNull String one, @NonNull String many) {
        static WorkNounDTO from(Words words) {
            return new WorkNounDTO(words.one(), words.many());
        }
    }

    public record WorkEventDTO(
            @NonNull
            @Schema(
                    description = "The event as a practice selects it. An event of each tool has one name",
                    example = "opened")
            String key,

            @NonNull @Schema(description = "The event in the words of its tool")
            String label) {}
}
