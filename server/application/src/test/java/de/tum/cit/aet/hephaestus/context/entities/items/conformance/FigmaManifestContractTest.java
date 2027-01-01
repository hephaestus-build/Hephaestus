package de.tum.cit.aet.hephaestus.context.entities.items.conformance;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.IntegrationManifestRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.IntegrationManifest;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.context.evidence.submission.adapter.CapturedBoardDescriptor;
import de.tum.cit.aet.hephaestus.context.integrations.figma.declaration.FigmaManifest;
import de.tum.cit.aet.hephaestus.context.integrations.figma.entities.items.FigmaFileDescriptor;
import java.util.List;
import org.junit.jupiter.api.Test;

class FigmaManifestContractTest extends IntegrationManifestContractTest {

    @Override
    protected IntegrationManifest manifest() {
        return new FigmaManifest();
    }

    @Override
    protected List<ItemDescriptor> descriptors() {
        return List.of(new FigmaFileDescriptor(), new CapturedBoardDescriptor());
    }

    @Test
    void shouldKeepDesignVersionsSeparateFromSubmittedBoards() {
        var registry = new IntegrationManifestRegistry(List.of(manifest()));
        var figma = registry.manifestFor(IntegrationKind.FIGMA).orElseThrow();
        assertThat(figma.kind().family()).isEqualTo(IntegrationFamily.SUBMISSION);
        assertThat(IntegrationKind.of(IdentityProviderType.FIGMA)).isEqualTo(figma.kind());
        assertThat(figma.reviewContribution().observes()).containsExactly(FigmaFileDescriptor.FILE);
        assertThat(figma.reviewContribution().raises()).containsExactly(FigmaFileDescriptor.UPDATED);
        assertThat(FigmaFileDescriptor.UPDATED.common()).isEqualTo("new_version");
        assertThat(new FigmaFileDescriptor().reviewable()).isTrue();
        assertThat(figma.submittedKinds()).containsExactly(CapturedBoardDescriptor.BOARD);
    }
}
