package de.tum.cit.aet.hephaestus.context.queries.workspace;

import de.tum.cit.aet.hephaestus.context.entities.items.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.IntegrationManifest;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEventDefinition;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkType;
import de.tum.cit.aet.hephaestus.context.queries.workspace.WorkTypeDTO.WorkEventDTO;
import de.tum.cit.aet.hephaestus.context.queries.workspace.WorkTypeDTO.WorkNounDTO;
import de.tum.cit.aet.hephaestus.context.queries.workspace.WorkTypeDTO.WorkStatusDTO;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** The types of work of a tool, with the events and copies that the tool supports for them. */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ToolWorkTypes {
    private final ItemDescriptorRegistry descriptors;

    public List<WorkTypeDTO> of(IntegrationManifest manifest) {
        return manifest.workTypes().stream().map(type -> type(manifest, type)).toList();
    }

    private WorkTypeDTO type(IntegrationManifest manifest, WorkType type) {
        var descriptor = descriptors.require(type.kind());
        var contribution = manifest.reviewContribution();
        var events = descriptor.events().stream()
                .filter(event -> event.trigger() == ItemEventDefinition.Trigger.SCHEDULED
                        || contribution.raises().contains(event.name()))
                .map(event -> new WorkEventDTO(event.name().value(), event.displayName(), event.versionScheme()))
                .toList();
        var copies = contribution.delivers().getOrDefault(type.kind(), Set.of()).stream()
                .filter(descriptor.copyCapabilities()::contains)
                .sorted()
                .toList();
        return new WorkTypeDTO(
                type.key(manifest.kind()),
                type.kind().value(),
                WorkNounDTO.from(manifest.nameFor(descriptor)),
                type.statuses().stream().map(WorkStatusDTO::from).toList(),
                descriptor.words().group(),
                WorkNounDTO.from(descriptor.words().part()),
                events,
                descriptor.roles().stream().sorted().toList(),
                // Only the roles from the descriptor participate in practice selection.
                Stream.concat(
                                descriptor.roles().stream().sorted().map(Enum::name),
                                descriptor.words().additionalRoles().stream())
                        .distinct()
                        .toList(),
                copies);
    }
}
