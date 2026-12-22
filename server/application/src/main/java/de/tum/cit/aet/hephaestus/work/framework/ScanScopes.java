package de.tum.cit.aet.hephaestus.work.framework;

import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemLister;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Component;

/**
 * The item kinds that a scan reviews as a whole: the container kinds of the adapters' listers. A scan enumerates the
 * members of such an item through its lister, so the core asks this registry and names no kind (ADR 0095).
 */
@Component
@NamedInterface(name = "registry", propagate = false)
public class ScanScopes {
    private final Set<String> kinds;

    public ScanScopes(List<ItemLister> listers) {
        this.kinds =
                listers.stream().map(lister -> lister.containerKind().value()).collect(Collectors.toUnmodifiableSet());
    }

    public boolean contains(ItemKind kind) {
        return kinds.contains(kind.value());
    }

    /** Whether a stored kind, such as the kind of a schedule or a setup, is a scan scope. */
    public boolean contains(String kind) {
        return kinds.contains(kind);
    }

    /** The kinds as the item table stores them, sorted, for a query parameter. */
    public List<String> values() {
        return kinds.stream().sorted().toList();
    }
}
