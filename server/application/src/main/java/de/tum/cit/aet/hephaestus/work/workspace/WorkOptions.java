package de.tum.cit.aet.hephaestus.work.workspace;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.registry.IntegrationManifestRegistry;
import de.tum.cit.aet.hephaestus.work.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.work.spi.IntegrationManifest;
import de.tum.cit.aet.hephaestus.work.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.work.spi.ItemEventDefinition;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.workspace.WorkOptionsDTO.WorkEventDTO;
import de.tum.cit.aet.hephaestus.work.workspace.WorkOptionsDTO.WorkNounDTO;
import de.tum.cit.aet.hephaestus.work.workspace.WorkOptionsDTO.WorkOptionDTO;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** The kinds of work of each tool, with the events and copies that the tool supports for them. */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class WorkOptions {
    private final IntegrationManifestRegistry manifests;
    private final ItemDescriptorRegistry descriptors;

    public WorkOptionsDTO options(Map<IntegrationKind, List<ProviderReference>> providers) {
        return new WorkOptionsDTO(providers.entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .flatMap(entry -> manifests.manifestFor(entry.getKey()).stream()
                        .flatMap(manifest -> optionsFor(manifest, entry.getValue())))
                .toList());
    }

    private Stream<WorkOptionDTO> optionsFor(IntegrationManifest manifest, List<ProviderReference> origins) {
        var contribution = manifest.reviewContribution();
        return Stream.concat(contribution.observes().stream(), manifest.submittedKinds().stream())
                .distinct()
                .sorted(Comparator.comparing(ItemKind::value))
                .map(descriptors::require)
                .map(descriptor -> option(manifest, descriptor, origins));
    }

    private static WorkOptionDTO option(
            IntegrationManifest manifest, ItemDescriptor descriptor, List<ProviderReference> origins) {
        var contribution = manifest.reviewContribution();
        var kind = descriptor.kind();
        var events = descriptor.events().stream()
                .filter(event -> event.trigger() == ItemEventDefinition.Trigger.SCHEDULED
                        || contribution.raises().containsKey(event.name()))
                .map(event -> new WorkEventDTO(event.name().value(), event.displayName(), event.versionScheme()))
                .toList();
        var copies = contribution.delivers().getOrDefault(kind, Set.of()).stream()
                .filter(descriptor.copyCapabilities()::contains)
                .sorted()
                .toList();
        return new WorkOptionDTO(
                kind.value(),
                manifest.kind(),
                List.copyOf(origins),
                descriptor.words().group(),
                WorkNounDTO.from(manifest.nameFor(descriptor)),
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
