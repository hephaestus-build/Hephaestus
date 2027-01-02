package de.tum.cit.aet.hephaestus.context.queries.workspace;

import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Kind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.IntegrationManifest;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.queries.workspace.WorkTypeDTO.WorkEventDTO;
import de.tum.cit.aet.hephaestus.context.queries.workspace.WorkTypeDTO.WorkNounDTO;
import de.tum.cit.aet.hephaestus.context.queries.workspace.WorkTypeDTO.WorkStatusDTO;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** The types of work that the lists show of a tool, in its own words. */
public final class ToolWorkTypes {
    private ToolWorkTypes() {}

    public static List<WorkTypeDTO> of(IntegrationManifest manifest) {
        return manifest.listed().stream()
                .map(kind -> type(kind, Objects.requireNonNull(manifest.kinds().get(kind.value()))))
                .toList();
    }

    private static WorkTypeDTO type(ItemKind kind, Kind declared) {
        return new WorkTypeDTO(
                kind.value(),
                WorkNounDTO.from(declared.name()),
                declared.states().stream().map(WorkStatusDTO::from).toList(),
                declared.events().entrySet().stream()
                        .filter(event -> !event.getKey().ours())
                        .sorted(Map.Entry.comparingByKey())
                        .map(event -> new WorkEventDTO(
                                event.getKey().wire(), event.getValue().label()))
                        .toList(),
                declared.common().equals(kind.value()) ? null : declared.common());
    }
}
