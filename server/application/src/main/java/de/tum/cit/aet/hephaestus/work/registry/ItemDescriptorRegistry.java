package de.tum.cit.aet.hephaestus.work.registry;

import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.work.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.work.spi.ItemEventDefinition;
import de.tum.cit.aet.hephaestus.work.spi.ItemEventName;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.OccasionKind;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Component;

// Duplicate descriptors must fail: bean order cannot determine a kind's events or delivery capabilities.
@Component
@NamedInterface(name = "registry", propagate = false)
public class ItemDescriptorRegistry {

    private final Map<ItemKind, ItemDescriptor> byKind;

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
}
