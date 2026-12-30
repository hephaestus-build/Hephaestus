package de.tum.cit.aet.hephaestus.work.spi;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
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

    /** Every kind of activity that the tool's reads send, in the tool's words. */
    default List<ActivityWord> activityWords() {
        return List.of();
    }

    /** The key of a type of work: the tool and its own name of the kind. It stands in addresses and never changes. */
    default String workType(ItemKind kind) {
        return kind().path() + kind.value().substring(kind.value().indexOf('.'));
    }

    default ItemDescriptor.Words nameFor(ItemDescriptor descriptor) {
        return descriptor.words().name();
    }

    /**
     * The practice-review section of a manifest. {@link #raises()} is deliberately a subset of what
     * the item's {@link ItemDescriptor} declares — the descriptor states what the domain can
     * express, this states what one vendor delivers of it — so the gap reads as a dormant binding
     * rather than a practice that quietly never fires for that vendor's workspaces.
     *
     * @param raises the events of the observed kinds that this tool's handlers raise
     * @param delivers the lanes of each kind that the tool has a writer for
     */
    record ReviewContribution(
            Set<ItemKind> observes, Set<ItemEventName> raises, Map<ItemKind, Set<CopyCapability>> delivers) {
        private static final ReviewContribution NONE = new ReviewContribution(Set.of(), Set.of(), Map.of());

        public ReviewContribution {
            observes = Set.copyOf(Objects.requireNonNullElse(observes, Set.of()));
            raises = Set.copyOf(Objects.requireNonNullElse(raises, Set.of()));
            delivers = Objects.requireNonNullElse(delivers, Map.<ItemKind, Set<CopyCapability>>of()).entrySet().stream()
                    .collect(Collectors.toUnmodifiableMap(Map.Entry::getKey, entry -> Set.copyOf(entry.getValue())));
        }

        /** An integration with no review contribution. */
        public static ReviewContribution none() {
            return NONE;
        }
    }
}
