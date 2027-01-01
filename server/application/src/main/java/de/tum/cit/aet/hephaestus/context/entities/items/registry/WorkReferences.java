package de.tum.cit.aet.hephaestus.context.entities.items.registry;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference.Noun;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference.Origin;
import de.tum.cit.aet.hephaestus.context.entities.items.contract.ItemOrigins;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class WorkReferences implements ItemOrigins.References {
    private final IntegrationManifestRegistry manifests;
    private final ItemDescriptorRegistry descriptors;

    public Noun noun(IntegrationKind provider, ItemKind kind) {
        var name = name(provider, kind);
        return new Noun(name.one(), name.many());
    }

    private ItemOrigins.Name name(IntegrationKind provider, ItemKind kind) {
        return descriptors
                .descriptorFor(kind)
                .map(descriptor -> {
                    var words = manifests
                            .manifestFor(provider)
                            .map(manifest -> manifest.nameFor(descriptor))
                            .orElse(descriptor.words().name());
                    return new ItemOrigins.Name(words.one(), words.many());
                })
                .orElseGet(() -> new ItemOrigins.Name("work", "work"));
    }

    @Override
    public ItemOrigins.Name name(String tool, String kind) {
        return name(IntegrationKind.fromName(tool), new ItemKind(kind));
    }

    @Override
    public Optional<ItemOrigins.Submission> submission(String kind) {
        var item = new ItemKind(kind);
        var tools = manifests.registeredKinds().stream()
                .filter(tool -> manifests
                        .manifestFor(tool)
                        .orElseThrow()
                        .submittedKinds()
                        .contains(item))
                .toList();
        if (tools.size() != 1) return Optional.empty();
        var tool = tools.getFirst();
        var origin = Origin.submission(tool);
        return Optional.of(
                new ItemOrigins.Submission(origin.sourceKey(), origin.provider(), origin.name(), name(tool, item)));
    }
}
