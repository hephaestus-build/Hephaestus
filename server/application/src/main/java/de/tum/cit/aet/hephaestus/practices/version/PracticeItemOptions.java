package de.tum.cit.aet.hephaestus.practices.version;

import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.work.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.work.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.work.spi.ItemEventDefinition;
import de.tum.cit.aet.hephaestus.work.spi.ItemEventName;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.OccasionKind;
import java.util.Collection;
import lombok.RequiredArgsConstructor;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Component;

@NamedInterface(name = "version", propagate = false)
@Component
@RequiredArgsConstructor
public class PracticeItemOptions {
    private final ItemDescriptorRegistry items;

    public ItemDescriptor require(ItemKind kind) {
        return items.descriptorFor(kind).orElseThrow(() -> new InvalidInputException("Choose a supported item kind."));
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

    public Collection<ItemDescriptor> all() {
        return items.all();
    }
}
