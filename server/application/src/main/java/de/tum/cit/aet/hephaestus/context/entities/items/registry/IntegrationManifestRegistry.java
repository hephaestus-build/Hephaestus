package de.tum.cit.aet.hephaestus.context.entities.items.registry;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.EventType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.EventUse;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Kind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.IntegrationManifest;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Component;

/**
 * Per-kind manifest registry. Built from constructor-injected
 * {@link IntegrationManifest} beans; duplicate-kind declarations fail-fast.
 */
@Component
@NamedInterface(name = "registry", propagate = false)
public class IntegrationManifestRegistry {

    private final Map<IntegrationKind, IntegrationManifest> byKind;
    private final Map<String, Kind> kinds;

    public IntegrationManifestRegistry(List<IntegrationManifest> manifests) {
        for (var manifest : manifests) manifest.kind().requireDeclared();
        this.byKind = manifests.stream()
                .collect(Collectors.toUnmodifiableMap(IntegrationManifest::kind, m -> m, (a, b) -> {
                    throw new IllegalStateException("Duplicate IntegrationManifest for kind=" + a.kind()
                            + ": "
                            + a.getClass()
                            + " vs "
                            + b.getClass());
                }));
        kinds = manifests.stream()
                .flatMap(manifest -> manifest.kinds().entrySet().stream())
                .collect(Collectors.toUnmodifiableMap(Map.Entry::getKey, Map.Entry::getValue, (a, b) -> {
                    throw new IllegalStateException("Two tools declare the kind " + a.name());
                }));
    }

    public Set<IntegrationKind> registeredKinds() {
        return byKind.keySet();
    }

    public Optional<IntegrationManifest> manifestFor(IntegrationKind kind) {
        return Optional.ofNullable(byKind.get(kind));
    }

    /** What a tool declares of a kind of item. Empty for a kind that no tool has. */
    public Optional<Kind> kind(ItemKind kind) {
        return Optional.ofNullable(kinds.get(kind.value()));
    }

    /** The name that a tool gives a kind it shares with other tools. A kind of no tool has only its own name. */
    public String common(ItemKind kind) {
        return kind(kind).map(Kind::common).orElse(kind.value());
    }

    /** Whether a version has at most one event of this type. So it is for a type that the kind does not declare. */
    public boolean oncePerVersion(ItemKind kind, EventType name) {
        // The pull request can keep its version while its issue changes again.
        if (name.equals(EventType.CLOSED_ISSUE_EDITED)) return false;
        return kind(kind)
                .map(item -> item.events().get(name))
                .map(EventUse::oncePerVersion)
                .orElse(true);
    }
}
