package de.tum.cit.aet.hephaestus.learning.version;

import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Kind;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.AboutRole;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/**
 * The review events and About role that a definition declares but its item kind does not offer.
 * Authoring additionally refuses an offered event that is not bindable for authoring. A stored version keeps such
 * an event, because the item kind still raises it.
 */
@NamedInterface(name = "version", propagate = false)
public record UnofferedItemCapabilities(
        List<String> events, @Nullable AboutRole about) {
    public UnofferedItemCapabilities {
        events = List.copyOf(events);
    }

    /** Returns null when the item kind offers every declared review event and the About role. */
    public static @Nullable UnofferedItemCapabilities of(Kind item, PracticeDefinition definition) {
        var events = definition.reviewOn().events().stream()
                .filter(event -> item.events().keySet().stream()
                        .noneMatch(option -> option.wire().equals(event)))
                .toList();
        var about = definition.about();
        var unofferedAbout = about == null || item.roles().contains(about.person()) ? null : about;
        return events.isEmpty() && unofferedAbout == null
                ? null
                : new UnofferedItemCapabilities(events, unofferedAbout);
    }
}
