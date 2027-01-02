package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Kind;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/** The words, the places and the work of one tool. What the tool can do is not declared: its adapter has a class for it. */
public interface IntegrationManifest {
    IntegrationKind kind();

    /** Work a member submits directly, without a connection or a provider event. */
    default Set<ItemKind> submittedKinds() {
        return Set.of();
    }

    /** The tool's structure, outermost first. A tool without one has its connection as its only place. */
    default List<PlaceKind> placeKinds() {
        return List.of();
    }

    /** Each kind of item that the tool has, by its key. The reader of the tool gives the same declaration. */
    Map<String, Kind> kinds();

    /** The kinds that the lists of work show, in the tool's order. */
    default List<ItemKind> listed() {
        return List.of();
    }

    /** The kinds that Hephaestus reads through a connection. A kind that a member submits is not one of them. */
    default Set<ItemKind> imported() {
        var submitted = submittedKinds();
        return listed().stream().filter(kind -> !submitted.contains(kind)).collect(Collectors.toUnmodifiableSet());
    }

    /** Every kind of activity that the tool's reads send. */
    default List<CountedActivity> countedActivities() {
        return List.of();
    }
}
