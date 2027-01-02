package de.tum.cit.aet.hephaestus.context.entities.items.registry;

import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Kind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PartType;
import de.tum.cit.aet.hephaestus.context.entities.items.ReviewPart;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceKind;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Component;

// Duplicate descriptors must fail: bean order cannot determine the sources or delivery capabilities of a kind.
@Component
@NamedInterface(name = "registry", propagate = false)
public class ItemDescriptorRegistry {

    private final Map<ItemKind, ItemDescriptor> byKind;
    private final Map<SourceKind, ReviewPart> parts;
    private final IntegrationManifestRegistry manifests;

    public ItemDescriptorRegistry(List<ItemDescriptor> descriptors, IntegrationManifestRegistry manifests) {
        this.manifests = manifests;
        this.byKind = descriptors.stream()
                .collect(Collectors.toUnmodifiableMap(ItemDescriptor::kind, d -> d, (a, b) -> {
                    throw new IllegalStateException("Duplicate ItemDescriptor for kind="
                            + a.kind()
                            + ": "
                            + a.getClass().getName()
                            + " vs "
                            + b.getClass().getName());
                }));
        parts = descriptors.stream()
                .flatMap(item -> item.reviewParts().stream())
                .collect(Collectors.toUnmodifiableMap(ReviewPart::kind, part -> part, (a, b) -> {
                    if (!a.equals(b)) throw new IllegalStateException("Conflicting declarations for " + a.kind());
                    return a;
                }));
    }

    public Collection<ItemDescriptor> all() {
        return byKind.values();
    }

    public Optional<ItemDescriptor> descriptorFor(ItemKind kind) {
        return Optional.ofNullable(byKind.get(kind));
    }

    public String common(ItemKind kind) {
        return manifests.common(kind);
    }

    /** What the tool of a kind declares of it: its parts, its events and its roles. */
    public Kind declared(ItemKind kind) {
        return manifests.kind(kind).orElseThrow(() -> new InvalidInputException("Choose a supported item kind."));
    }

    /** The kinds that a practice reviews if it names this common kind. */
    public List<ItemDescriptor> reviewable(String common) {
        return all().stream()
                .filter(item -> item.reviewable() && common(item.kind()).equals(common))
                .sorted(Comparator.comparing(item -> item.kind().value()))
                .toList();
    }

    public ItemDescriptor require(ItemKind kind) {
        return descriptorFor(kind).orElseThrow(() -> new InvalidInputException("Choose a supported item kind."));
    }

    public ReviewPart requireSource(SourceKind source) {
        return Optional.ofNullable(parts.get(source))
                .orElseThrow(() -> new IllegalArgumentException("Unknown source kind: " + source));
    }

    public boolean isSourceUsePermitted(SourceKind source, SourceUsePurpose purpose) {
        return requireSource(source).uses().contains(purpose);
    }

    /**
     * A discussion can include more than one source. Check the policy for each of them. A thread holds the comments of a
     * discussion and has no source of its own. An open without a part shows the fields of the item, which its record
     * holds.
     */
    public List<SourceKind> openedSources(String nativeKind, String type) {
        String part = type.equals(PartType.THREAD.wire()) ? PartType.COMMENT.wire() : type;
        return all().stream()
                .filter(item -> item.kind().value().equals(nativeKind) && item.reviewable())
                .flatMap(item -> part.isEmpty()
                        ? Stream.of(item.evidence().recordSource())
                        : item.reviewParts().stream()
                                .filter(source -> source.followFrom().isEmpty())
                                .filter(source -> source.part().equals(part)
                                        || part.equals(item.rest().get(source.kind())))
                                .map(ReviewPart::kind))
                .distinct()
                .sorted()
                .toList();
    }

    /** A relation used as proof must start at the declared part, including a second relation needed for completeness. */
    public boolean permitsFollow(String nativeKind, String part, String relation) {
        return all().stream()
                .filter(item -> item.kind().value().equals(nativeKind))
                .allMatch(item -> item.reviewParts().stream()
                        .filter(source -> source.followFrom().isPresent())
                        .filter(source -> relation.equals(source.part())
                                || relation.equals(item.rest().get(source.kind())))
                        .allMatch(source -> source.followFrom().orElseThrow().equals(part)));
    }

    public Set<SourceKind> sourcesFor(String kind) {
        return all().stream()
                .filter(item ->
                        item.kind().value().equals(kind) || common(item.kind()).equals(kind))
                .flatMap(item -> item.reviewParts().stream())
                .map(ReviewPart::kind)
                .collect(Collectors.toUnmodifiableSet());
    }
}
