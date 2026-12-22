package de.tum.cit.aet.hephaestus.work.spi;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.Capabilities;
import de.tum.cit.aet.hephaestus.connections.api.Capability;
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

    String displayName();

    /** The same for a disabled provider: {@link #enabled()} alone says whether this instance runs it. */
    Capabilities capabilities();

    /**
     * A disabled vendor still declares its item kinds and events. Gate credential providers,
     * subject parsers and handlers instead of the manifest.
     */
    default boolean enabled() {
        return true;
    }

    /**
     * The addresses that the provider posts to, each {@code /webhooks/<kind>} or a path below it. {@code
     * SecurityConfig} opens them without a sign-in, so the receiver behind each one checks the signature or credential
     * of a delivery before it stores anything. The same for a disabled provider.
     */
    default Set<String> webhookPaths() {
        return Set.of();
    }

    /** Every integration declares its review contribution, including {@link ReviewContribution#none()}. */
    ReviewContribution reviewContribution();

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
     * @param raises every entry must be declared by that kind's descriptor and backed by an
     *     ingested event of this integration
     * @param delivers each lane is held to the {@link Capability} that carries it
     */
    record ReviewContribution(
            Set<ItemKind> observes,
            Map<ItemKind, Set<ItemEventName>> raises,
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

        public Set<ItemEventName> allRaisedEvents() {
            return raises.values().stream().flatMap(Set::stream).collect(Collectors.toUnmodifiableSet());
        }

        private static <V> Map<ItemKind, Set<V>> deepCopy(Map<ItemKind, Set<V>> source) {
            return source.entrySet().stream()
                    .collect(Collectors.toUnmodifiableMap(Map.Entry::getKey, entry -> Set.copyOf(entry.getValue())));
        }
    }
}
