package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Kind;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/** The words, the places and the work of one tool. What the tool can do is not declared: its adapter has a class for it. */
public interface IntegrationManifest {
    IntegrationKind kind();

    /** Every integration declares its review contribution, including {@link ReviewContribution#none()}. */
    ReviewContribution reviewContribution();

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

    /** Every kind of activity that the tool's reads send, in the tool's words. */
    default List<ActivityWord> activityWords() {
        return List.of();
    }

    /**
     * The practice-review section of a manifest.
     *
     * @param delivers the lanes of each kind that the tool has a writer for
     */
    record ReviewContribution(Set<ItemKind> observes, Map<ItemKind, Set<CopyCapability>> delivers) {
        private static final ReviewContribution NONE = new ReviewContribution(Set.of(), Map.of());

        public ReviewContribution {
            observes = Set.copyOf(Objects.requireNonNullElse(observes, Set.of()));
            delivers = Objects.requireNonNullElse(delivers, Map.<ItemKind, Set<CopyCapability>>of()).entrySet().stream()
                    .collect(Collectors.toUnmodifiableMap(Map.Entry::getKey, entry -> Set.copyOf(entry.getValue())));
        }

        /** An integration with no review contribution. */
        public static ReviewContribution none() {
            return NONE;
        }
    }
}
