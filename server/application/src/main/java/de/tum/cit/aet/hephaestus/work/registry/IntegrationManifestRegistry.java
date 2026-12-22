package de.tum.cit.aet.hephaestus.work.registry;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderNames;
import de.tum.cit.aet.hephaestus.platform.web.UnknownVocabulary;
import de.tum.cit.aet.hephaestus.work.spi.IntegrationManifest;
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
public class IntegrationManifestRegistry implements ProviderNames.Registered {

    private final Map<IntegrationKind, IntegrationManifest> byKind;

    public IntegrationManifestRegistry(List<IntegrationManifest> manifests) {
        this.byKind = manifests.stream()
                .collect(Collectors.toUnmodifiableMap(IntegrationManifest::kind, m -> m, (a, b) -> {
                    throw new IllegalStateException("Duplicate IntegrationManifest for kind=" + a.kind()
                            + ": "
                            + a.getClass()
                            + " vs "
                            + b.getClass());
                }));
    }

    @Override
    public Set<IntegrationKind> registeredKinds() {
        return byKind.keySet();
    }

    public Optional<IntegrationManifest> manifestFor(IntegrationKind kind) {
        return Optional.ofNullable(byKind.get(kind));
    }

    @Override
    public String displayName(IntegrationKind kind) {
        return manifestFor(kind)
                .map(IntegrationManifest::displayName)
                .orElseGet(() -> UnknownVocabulary.label("integration", kind.name(), "another integration"));
    }
}
