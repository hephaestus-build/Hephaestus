package de.tum.cit.aet.hephaestus.work.registry;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference.Noun;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference.Origin;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference.Visible;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import lombok.RequiredArgsConstructor;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
@NamedInterface(name = "registry", propagate = false)
public class WorkReferences {
    private final IntegrationManifestRegistry manifests;
    private final ItemDescriptorRegistry descriptors;

    public Noun noun(IntegrationKind provider, ItemKind kind) {
        return descriptors
                .descriptorFor(kind)
                .map(descriptor -> {
                    var words = manifests
                            .manifestFor(provider)
                            .map(manifest -> manifest.nameFor(descriptor))
                            .orElse(descriptor.words().name());
                    return new Noun(words.one(), words.many());
                })
                .orElseGet(() -> new Noun("work", "work"));
    }

    /** The caller has proved that the reader opened this board. A board key must never be its display id. */
    public ProviderReference submission(ItemKind kind, long sourceId) {
        var tools = manifests.registeredKinds().stream()
                .filter(tool -> manifests
                        .manifestFor(tool)
                        .orElseThrow()
                        .submittedKinds()
                        .contains(kind))
                .toList();
        if (tools.size() != 1) return ProviderReference.UNAVAILABLE;
        var tool = tools.getFirst();
        return new Visible(
                "AVAILABLE",
                Long.toString(sourceId),
                kind.value(),
                Origin.submission(tool),
                noun(tool, kind),
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null);
    }
}
