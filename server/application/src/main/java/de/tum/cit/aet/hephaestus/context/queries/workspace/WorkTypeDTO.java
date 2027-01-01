package de.tum.cit.aet.hephaestus.context.queries.workspace;

import com.fasterxml.jackson.annotation.JsonProperty;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.CopyCapability;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemDescriptor.Words;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEventName;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemVersionScheme;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.AboutRole;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

@Schema(name = "WorkType", description = "One type of work as its tool has it")
public record WorkTypeDTO(
        @NonNull
        @Schema(
                description = "The type in addresses and filters, with its tool in front",
                example = "gitlab.merge_request")
        String key,

        @NonNull @Schema(description = "The native kind of the item")
        String kind,

        @NonNull WorkNounDTO name,

        @NonNull
        @Schema(description = "In the tool's order. An item is in at most one; empty if the type has only activity")
        List<WorkStatusDTO> statuses,

        @NonNull String group,
        @NonNull WorkNounDTO part,
        @NonNull List<WorkEventDTO> events,
        @NonNull List<AboutRole> roles,
        @NonNull List<String> peopleRoles,
        @NonNull List<CopyCapability> onWork) {

    @JsonProperty
    @Schema(description = "The kind of work a practice selects across tools")
    public @Nullable String practiceKind() {
        var common = new ItemKind(kind).common();
        return common.equals(kind) ? null : common;
    }

    @Schema(name = "WorkStatus")
    public record WorkStatusDTO(
            @NonNull String code,
            @NonNull String label,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "Whether such work is not finished")
            boolean open,

            @Schema(description = "Which people of the item have the next step; absent if it waits for nobody")
            WorkType.@Nullable WaitsFor waitsFor) {
        static WorkStatusDTO from(WorkType.Status status) {
            return new WorkStatusDTO(status.code(), status.label(), status.open(), status.waitsFor());
        }
    }

    public record WorkNounDTO(@NonNull String one, @NonNull String many) {
        static WorkNounDTO from(Words words) {
            return new WorkNounDTO(words.one(), words.many());
        }
    }

    public record WorkEventDTO(
            @NonNull String key,
            @NonNull String label,
            @NonNull ItemVersionScheme versionScheme) {
        @JsonProperty
        @Schema(description = "The event a practice selects across tools")
        public String practiceEvent() {
            return new ItemEventName(key).common();
        }
    }
}
