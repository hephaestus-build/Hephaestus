package de.tum.cit.aet.hephaestus.work.conformance;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.work.integrations.figma.FigmaFileDescriptor;
import de.tum.cit.aet.hephaestus.work.integrations.figma.manifest.FigmaManifest;
import de.tum.cit.aet.hephaestus.work.registry.IntegrationManifestRegistry;
import de.tum.cit.aet.hephaestus.work.spi.IntegrationManifest;
import de.tum.cit.aet.hephaestus.work.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.work.submission.adapter.CapturedBoardDescriptor;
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
