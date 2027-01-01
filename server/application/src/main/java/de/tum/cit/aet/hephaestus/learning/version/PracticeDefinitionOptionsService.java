package de.tum.cit.aet.hephaestus.learning.version;

import de.tum.cit.aet.hephaestus.context.entities.items.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEventCoverage;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEventDefinition;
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
import java.util.Map.Entry;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class PracticeDefinitionOptionsService {
    private final ItemDescriptorRegistry items;
    private final WorkDeclarations work;
    private final ItemEventCoverage coverage;

    public PracticeDefinitionOptionsDTO options(@Nullable Long workspaceId) {
        var connected = workspaceId == null
                ? Map.<ItemKind, WorkDeclarations.Declaration>of()
                : work.connected(workspaceId).stream()
                        .collect(Collectors.toMap(WorkDeclarations.Declaration::kind, Function.identity()));
        var available = items.all().stream()
                .filter(d -> workspaceId == null || d.kind().isCapturedWork() || connected.containsKey(d.kind()))
                .toList();
        return new PracticeDefinitionOptionsDTO(available.stream()
                .filter(ItemDescriptor::reviewable)
                .map(item -> item.kind().common())
                .distinct()
                .sorted()
                .map(kind -> options(new PracticeKind(kind), workspaceId, available, connected))
                .toList());
    }

    private PracticeItemTypeOptionDTO options(
            PracticeKind kind,
            @Nullable Long workspaceId,
            List<ItemDescriptor> available,
            Map<ItemKind, WorkDeclarations.Declaration> connected) {
        var variants = kind.descriptors(available);
        // A submission has its own reads. It neither emits events nor names an author of the work.
        var live = variants.stream().filter(d -> !d.kind().isCapturedWork()).toList();
        var descriptors = live.isEmpty() ? variants : live;
        var submitted = variants.stream()
                .filter(d -> d.kind().isCapturedWork())
                .flatMap(d -> d.reviewParts().stream())
                .toList();
        var item = descriptors.getFirst();
        var events = descriptors.stream()
                .flatMap(d -> d.events().stream())
                .filter(ItemEventDefinition::bindableForAuthoring)
                .collect(Collectors.groupingBy(event -> event.name().common()));
        var capabilities = item.reviewCapabilities();
        var readSources = Stream.concat(item.reviewParts().stream(), submitted.stream())
                .distinct()
                .filter(source -> submitted.contains(source)
                        || descriptors.stream()
                                .allMatch(d -> d.reviewParts().contains(source)
                                        && (workspaceId == null
                                                || d.kind().isCapturedWork()
                                                || Objects.requireNonNull(connected.get(d.kind()))
                                                        .sources()
                                                        .contains(source.kind()))))
                .map(source -> new ReadSourceOptionDTO(
                        source.kind().value(),
                        source.displayName(),
                        source.memberOnly()
                                ? List.of(ReadNeed.OPTIONAL)
                                : descriptors.stream()
                                                .filter(d -> d.reviewParts().contains(source))
                                                .allMatch(d -> workspaceId == null
                                                        || d.kind().isCapturedWork()
                                                        || Objects.requireNonNull(connected.get(d.kind()))
                                                                .complete()
                                                                .contains(source.kind()))
                                        ? List.of(ReadNeed.REQUIRED, ReadNeed.COMPLETE, ReadNeed.OPTIONAL)
                                        : List.of(ReadNeed.REQUIRED, ReadNeed.OPTIONAL),
                        source.citation()))
                .toList();
        return new PracticeItemTypeOptionDTO(
                kind.value(),
                Character.toUpperCase(kind.value().charAt(0)) + kind.value().substring(1),
                events.entrySet().stream()
                        .filter(entry -> entry.getValue().size() == descriptors.size())
                        .sorted(Entry.comparingByKey())
                        .map(entry -> new ItemEventOptionDTO(
                                entry.getKey(),
                                entry.getValue().getFirst().displayName(),
                                entry.getValue().stream().allMatch(ItemEventDefinition::recommendedForAuthoring),
                                workspaceId != null
                                        && entry.getValue().stream()
                                                .anyMatch(event -> coverage.connectedCoverage(workspaceId)
                                                        .contains(event.name())),
                                entry.getValue().stream()
                                        .flatMap(event -> coverage.raisedBy(event.name()).stream())
                                        .distinct()
                                        .sorted()
                                        .toList()))
                        .toList(),
                item.roles().stream().sorted().toList(),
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
                item.roles().contains(AboutRole.AUTHOR)
                        && descriptors.stream().anyMatch(d -> work.commentsOn(d.kind())));
    }
}
