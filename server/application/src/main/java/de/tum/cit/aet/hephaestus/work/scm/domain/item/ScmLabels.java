package de.tum.cit.aet.hephaestus.work.scm.domain.item;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.work.registry.IntegrationManifestRegistry;
import de.tum.cit.aet.hephaestus.work.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemLabel;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** Snapshots and lists use the same words and numbers for the same item. */
@Component
@RequiredArgsConstructor
class ScmLabels {
    private final IntegrationManifestRegistry manifests;
    private final ItemDescriptorRegistry descriptors;

    List<String> providers() {
        return manifests.registeredKinds().stream()
                .filter(kind -> ScmManifest.find(manifests, kind).isPresent())
                .map(IntegrationKind::name)
                .toList();
    }

    ItemLabel label(
            long id,
            IntegrationKind provider,
            ItemKind kind,
            @Nullable Integer number,
            String title,
            @Nullable String container,
            @Nullable String url) {
        var manifest = ScmManifest.find(manifests, provider).orElseThrow(ScmItemAccess::invisible);
        String noun = manifest.nameFor(descriptors.require(kind)).one();
        String prefix = kind.equals(ScmItemEvents.PULL_REQUEST_REVIEW) ? "Review of " : "";
        String label = number == null ? title : prefix + manifest.nativeNumber(kind, number);
        return new ItemLabel(id, label, prefix + title, noun, number, container, url, manifest.kind());
    }
}
