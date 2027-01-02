package de.tum.cit.aet.hephaestus.learning.version;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.EventType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Kind;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.IntegrationManifestRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.evidence.EvidenceCollection;
import de.tum.cit.aet.hephaestus.context.evidence.WorkDeclarations;
import de.tum.cit.aet.hephaestus.learning.contract.ReadNeed;
import de.tum.cit.aet.hephaestus.learning.spi.ApplicabilityClauseKind;
import de.tum.cit.aet.hephaestus.learning.spi.PracticeKind;
import de.tum.cit.aet.hephaestus.learning.version.dto.ItemEventOptionDTO;
import de.tum.cit.aet.hephaestus.learning.version.dto.PracticeDefinitionOptionsDTO;
import de.tum.cit.aet.hephaestus.learning.version.dto.PracticeItemTypeOptionDTO;
import de.tum.cit.aet.hephaestus.learning.version.dto.ReadSourceOptionDTO;
import de.tum.cit.aet.hephaestus.learning.version.dto.StateDimensionDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.AboutRole;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class PracticeDefinitionOptionsService {
    private final ItemDescriptorRegistry items;
    private final IntegrationManifestRegistry manifests;
    private final WorkDeclarations work;

    public PracticeDefinitionOptionsDTO options(long workspaceId) {
        var connected = work.connected(workspaceId).stream()
                .collect(Collectors.toMap(WorkDeclarations.Declaration::kind, Function.identity()));
        var available = items.all().stream()
                .filter(d -> d.kind().isCapturedWork() || connected.containsKey(d.kind()))
                .toList();
        return new PracticeDefinitionOptionsDTO(available.stream()
                .filter(ItemDescriptor::reviewable)
                .map(item -> items.common(item.kind()))
                .distinct()
                .sorted()
                .map(kind -> options(new PracticeKind(kind), available, connected))
                .toList());
    }

    private PracticeItemTypeOptionDTO options(
            PracticeKind kind, List<ItemDescriptor> available, Map<ItemKind, WorkDeclarations.Declaration> connected) {
        var variants = items.reviewable(kind.value()).stream()
                .filter(available::contains)
                .toList();
        // A submission has its own reads. It neither emits events nor names an author of the work.
        var live = variants.stream().filter(d -> !d.kind().isCapturedWork()).toList();
        var descriptors = live.isEmpty() ? variants : live;
        var submitted = variants.stream()
                .filter(d -> d.kind().isCapturedWork())
                .flatMap(d -> d.reviewParts().stream())
                .toList();
        var item = descriptors.getFirst();
        var events = descriptors.stream()
                .flatMap(d -> declared(d).events().keySet().stream())
                .filter(ReviewOn::offers)
                .distinct()
                .sorted()
                .toList();
        var roles = Arrays.stream(AboutRole.values())
                .filter(role -> declared(item).roles().contains(role.person()))
                .toList();
        var capabilities = item.reviewCapabilities();
        var readSources = Stream.concat(item.reviewParts().stream(), submitted.stream())
                .distinct()
                .filter(source -> submitted.contains(source)
                        || descriptors.stream()
                                .allMatch(d -> d.reviewParts().contains(source)
                                        && (d.kind().isCapturedWork()
                                                || Objects.requireNonNull(connected.get(d.kind()))
                                                        .sources()
                                                        .contains(source.kind()))))
                .map(source -> new ReadSourceOptionDTO(
                        source.kind().value(),
                        source.displayName(),
                        descriptors.stream()
                                        .filter(d -> d.reviewParts().contains(source))
                                        .allMatch(d -> d.kind().isCapturedWork()
                                                || Objects.requireNonNull(connected.get(d.kind()))
                                                        .complete()
                                                        .contains(source.kind()))
                                ? List.of(ReadNeed.REQUIRED, ReadNeed.COMPLETE, ReadNeed.OPTIONAL)
                                : List.of(ReadNeed.REQUIRED, ReadNeed.OPTIONAL),
                        source.citation()))
                .toList();
        return new PracticeItemTypeOptionDTO(
                kind.value(),
                Character.toUpperCase(kind.value().charAt(0))
                        + kind.value().substring(1).replace('_', ' '),
                events.stream()
                        .map(event -> option(event, descriptors, connected))
                        .toList(),
                roles,
                readSources,
                capabilities.reviewOnStateDimensions().stream()
                        .map(dimension -> new StateDimensionDTO(
                                dimension.key(),
                                dimension.displayName(),
                                dimension.values().stream()
                                        .map(value -> new StateDimensionDTO.Value(value.value(), value.displayName()))
                                        .toList()))
                        .toList(),
                capabilities.appliesWhenSupportedAspects().stream()
                        .sorted()
                        .map(ApplicabilityClauseKind::valueOf)
                        .toList(),
                Arrays.stream(EvidenceCollection.values())
                        .filter(collection ->
                                capabilities.appliesWhenEvidenceCollections().contains(collection.id()))
                        .flatMap(collection -> readSources.stream()
                                .filter(source -> source.source()
                                        .equals(collection.sourceKind().value()))
                                .map(source -> new ReadSourceOptionDTO(
                                        collection.id(), collection.label(), source.needs(), source.citation())))
                        .toList(),
                roles.contains(AboutRole.AUTHOR) && descriptors.stream().anyMatch(d -> work.commentsOn(d.kind())));
    }

    private Kind declared(ItemDescriptor item) {
        return manifests.kind(item.kind()).orElseThrow();
    }

    private ItemEventOptionDTO option(
            EventType event, List<ItemDescriptor> descriptors, Map<ItemKind, WorkDeclarations.Declaration> connected) {
        var tools = descriptors.stream()
                .filter(d -> declared(d).events().containsKey(event))
                .toList();
        return new ItemEventOptionDTO(
                event.wire(),
                Objects.requireNonNull(declared(tools.getFirst()).events().get(event))
                        .label(),
                ReviewOn.recommends(event),
                tools.stream().anyMatch(d -> connected.containsKey(d.kind())),
                tools.stream()
                        .flatMap(d -> Stream.ofNullable(d.kind().sourceTool()))
                        .map(IntegrationKind::fromName)
                        .distinct()
                        .sorted()
                        .toList());
    }
}
