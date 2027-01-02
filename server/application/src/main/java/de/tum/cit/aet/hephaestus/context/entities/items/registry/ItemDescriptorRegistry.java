package de.tum.cit.aet.hephaestus.context.entities.items.registry;

import de.tum.cit.aet.hephaestus.context.entities.items.ReviewPart;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceKind;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEventDefinition;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEventName;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.OccasionKind;
import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Component;

// Duplicate descriptors must fail: bean order cannot determine a kind's events or delivery capabilities.
@Component
@NamedInterface(name = "registry", propagate = false)
public class ItemDescriptorRegistry {

    private final Map<ItemKind, ItemDescriptor> byKind;
    private final Map<SourceKind, ReviewPart> parts;

    public ItemDescriptorRegistry(List<ItemDescriptor> descriptors) {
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

    public ItemDescriptor require(ItemKind kind) {
        return descriptorFor(kind).orElseThrow(() -> new InvalidInputException("Choose a supported item kind."));
    }

    /**
     * How an occasion of {@code name} reaches its readiness edge; a name the kind does not declare is immediate. The
     * follow-up of carried practices ({@link ItemEventName#carried}) joins the quiet window as a continuing occasion.
     */
    public OccasionKind occasion(ItemKind kind, ItemEventName name) {
        if (name.equals(ItemEventName.carried(kind))) return OccasionKind.CONTINUING;
        return require(kind).events().stream()
                .filter(event -> event.name().equals(name))
                .map(ItemEventDefinition::occasion)
                .findFirst()
                .orElse(OccasionKind.IMMEDIATE);
    }

    /** Whether a version has at most one event of this name. So it is for a name that the kind does not declare. */
    public boolean oncePerVersion(ItemKind kind, ItemEventName name) {
        return descriptorFor(kind).stream()
                .flatMap(item -> item.events().stream())
                .filter(event -> event.name().equals(name))
                .allMatch(ItemEventDefinition::oncePerVersion);
    }

    public ReviewPart requireSource(SourceKind source) {
        return Optional.ofNullable(parts.get(source))
                .orElseThrow(() -> new IllegalArgumentException("Unknown source kind: " + source));
    }

    public boolean isSourceUsePermitted(SourceKind source, SourceUsePurpose purpose) {
        return requireSource(source).uses().contains(purpose);
    }

    /**
     * A discussion can include more than one source. Check the policy for each of them. An open without a part shows the
     * fields of the item, which its record holds.
     */
    public List<SourceKind> openedSources(String nativeKind, String part) {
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
                        item.kind().value().equals(kind) || item.kind().common().equals(kind))
                .flatMap(item -> item.reviewParts().stream())
                .map(ReviewPart::kind)
                .collect(Collectors.toUnmodifiableSet());
    }
}
