package de.tum.cit.aet.hephaestus.connections.integrations;

import de.tum.cit.aet.hephaestus.connections.integrations.AccessRule.AccessParameters;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemReads.ItemAccess;
import java.net.URI;
import java.util.List;
import java.util.Optional;
import org.springframework.modulith.NamedInterface;

/** Parts in reading order. An attachment is a native reference, never an authenticated URL. */
@NamedInterface(name = "integrations", propagate = false)
public record ItemContent(String item, String version, List<Part> parts) {
    public ItemContent {
        parts = List.copyOf(parts);
        if (item.isBlank()
                || version.isBlank()
                || parts.stream().map(Part::place).distinct().count() != parts.size())
            throw new IllegalArgumentException("Content needs an item, a version and distinct places");
    }

    @NamedInterface(name = "integrations", propagate = false)
    public enum Kind {
        TEXT,
        CODE,
        TABLE,
        IMAGE,
        FILE,
        FRAME,
        UNREADABLE
    }

    @NamedInterface(name = "integrations", propagate = false)
    public record Part(String place, Kind kind, String content, List<URI> links) {
        public Part {
            links = List.copyOf(links);
            if (place.isBlank()) throw new IllegalArgumentException("A part needs a place");
        }
    }

    @NamedInterface(name = "integrations", propagate = false)
    public record Target(String item, Optional<String> version, Optional<String> place) {
        public Target {
            if (item.isBlank()
                    || version.filter(String::isBlank).isPresent()
                    || place.filter(String::isBlank).isPresent())
                throw new IllegalArgumentException("Incomplete link target");
        }
    }

    @NamedInterface(name = "spi", propagate = false)
    public interface Links<A extends AccessParameters> {
        /** The framework has matched the configured origin. Never fetch the URL. */
        Optional<Target> parse(ItemAccess<A> access, URI origin, URI link);

        URI link(ItemAccess<A> access, URI origin, Target target);
        /** Empty when there is no unique match in this version. */
        Optional<String> locate(String place, ItemContent current);
    }
}
