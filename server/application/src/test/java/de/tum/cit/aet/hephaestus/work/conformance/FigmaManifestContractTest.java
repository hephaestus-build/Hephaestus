package de.tum.cit.aet.hephaestus.work.conformance;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.work.integrations.figma.manifest.FigmaManifest;
import de.tum.cit.aet.hephaestus.work.registry.IntegrationFrameworkBootstrap;
import de.tum.cit.aet.hephaestus.work.registry.IntegrationManifestRegistry;
import de.tum.cit.aet.hephaestus.work.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.work.registry.ReviewContractValidator;
import de.tum.cit.aet.hephaestus.work.spi.IntegrationManifest;
import de.tum.cit.aet.hephaestus.work.spi.ItemDescriptor;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class FigmaManifestContractTest extends IntegrationManifestContractTest {

    @Override
    protected IntegrationManifest manifest() {
        return new FigmaManifest();
    }

    @Override
    protected List<ItemDescriptor> descriptors() {
        return List.of();
    }

    @Test
    void shouldBootWithNoWorkspaceCredentialOrWebhookForFigma() {
        var registry = new IntegrationManifestRegistry(List.of(manifest()));
        var figma = registry.manifestFor(IntegrationKind.FIGMA).orElseThrow();
        assertThat(figma.kind().family()).isEqualTo(IntegrationFamily.SUBMISSION);
        assertThat(IntegrationKind.of(IdentityProviderType.FIGMA)).isEqualTo(figma.kind());
        assertThat(figma.capabilities().declared()).isEmpty();
        assertThat(figma.reviewContribution()).isEqualTo(IntegrationManifest.ReviewContribution.none());
        new IntegrationFrameworkBootstrap(
                        registry,
                        Map::of,
                        List.of(),
                        new ReviewContractValidator(new ItemDescriptorRegistry(descriptors()), List.of()))
                .validate();
    }
}
