package de.tum.cit.aet.hephaestus.work.spi;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.Capability;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;

/**
 * What one provider's adapter can do. The build and the server's start refuse a declared {@link Capability} without an
 * implementation, and an implementation without its declaration.
 *
 * <p>Capabilities say nothing about what the integration contributes to a practice review. That is the separate
 * {@link #reviewContribution()}.
 */
public interface IntegrationManifest {
    IntegrationKind kind();

    /** A tool declares the same capabilities even when this instance turns it off. */
    Capabilities capabilities();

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

    /** Whether a stored native review commit identifies the current work head; unknown without that authority. */
    default String reviewCommitFor(@Nullable String recordedCommit, @Nullable String currentHead) {
        return "UNKNOWN";
    }

    /**
     * The practice-review section of a manifest. {@link #raises()} is deliberately a subset of what
     * the item's {@link ItemDescriptor} declares — the descriptor states what the domain can
     * express, this states what one vendor delivers of it — so the gap reads as a dormant binding
     * rather than a practice that quietly never fires for that vendor's workspaces.
     *
     * @param raises each event of an observed kind and the names of this tool's handlers that raise it
     * @param delivers each lane is held to the {@link Capability} that carries it
     */
    record ReviewContribution(
            Set<ItemKind> observes,
            Map<ItemEventName, Set<String>> raises,
            Map<ItemKind, Set<CopyCapability>> delivers) {
        private static final ReviewContribution NONE = new ReviewContribution(Set.of(), Map.of(), Map.of());

        public ReviewContribution {
            observes = Set.copyOf(Objects.requireNonNullElse(observes, Set.of()));
            raises = deepCopy(Objects.requireNonNullElse(raises, Map.of()));
            delivers = deepCopy(Objects.requireNonNullElse(delivers, Map.of()));
        }

        /** An integration with no review contribution. */
        public static ReviewContribution none() {
            return NONE;
        }

        private static <K, V> Map<K, Set<V>> deepCopy(Map<K, Set<V>> source) {
            return source.entrySet().stream()
                    .collect(Collectors.toUnmodifiableMap(Map.Entry::getKey, entry -> Set.copyOf(entry.getValue())));
        }
    }
}
