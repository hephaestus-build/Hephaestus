package de.tum.cit.aet.hephaestus.integration.core.conformance;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProviderType;
import de.tum.cit.aet.hephaestus.integration.core.consumer.ConsumerSubjectMath;
import de.tum.cit.aet.hephaestus.integration.core.framework.IntegrationFrameworkBootstrap;
import de.tum.cit.aet.hephaestus.integration.core.framework.IntegrationManifestRegistry;
import de.tum.cit.aet.hephaestus.integration.core.framework.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.integration.core.framework.ReviewContractValidator;
import de.tum.cit.aet.hephaestus.integration.core.handler.IntegrationMessageHandlerRegistry;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationManifest;
import de.tum.cit.aet.hephaestus.integration.core.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.integration.core.webhook.IntegrationKindRouting;
import de.tum.cit.aet.hephaestus.integration.figma.manifest.FigmaManifest;
import java.util.List;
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
        assertThat(IdentityProviderType.FIGMA.kind()).isEqualTo(figma.kind());
        assertThat(figma.enabled()).isFalse();
        assertThat(figma.declaredCapabilities()).isEmpty();
        assertThat(figma.reviewContribution()).isEqualTo(IntegrationManifest.ReviewContribution.none());
        var routing = new IntegrationKindRouting();
        assertThat(routing.routes(figma.kind())).isFalse();
        assertThat(ConsumerSubjectMath.streamNameFor(figma.kind())).isEmpty();
        new IntegrationFrameworkBootstrap(
                        registry,
                        List.of(),
                        List.of(),
                        List.of(),
                        List.of(),
                        List.of(),
                        List.of(),
                        List.of(),
                        new ReviewContractValidator(
                                new ItemDescriptorRegistry(descriptors()),
                                new IntegrationMessageHandlerRegistry(List.of())),
                        routing)
                .validate();
    }
}
