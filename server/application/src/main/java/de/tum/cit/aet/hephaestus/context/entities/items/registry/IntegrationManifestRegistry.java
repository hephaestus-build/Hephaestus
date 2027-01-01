package de.tum.cit.aet.hephaestus.context.entities.items.registry;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.IntegrationManifest;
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
    }

    public Set<IntegrationKind> registeredKinds() {
        return byKind.keySet();
    }

    public Optional<IntegrationManifest> manifestFor(IntegrationKind kind) {
        return Optional.ofNullable(byKind.get(kind));
    }
}
