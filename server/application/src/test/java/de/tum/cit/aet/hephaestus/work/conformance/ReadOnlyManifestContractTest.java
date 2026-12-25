package de.tum.cit.aet.hephaestus.work.conformance;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.work.spi.CopyCapability;
import de.tum.cit.aet.hephaestus.work.spi.IntegrationManifest;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Reading an item does not make the provider a writer for feedback on that item. */
abstract class ReadOnlyManifestContractTest extends ItemReadContractTest {
    @Test
    void shouldRefuseAProviderCopyEvenWhenTheItemSupportsConversation() {
        var manifest = manifest();
        var contribution = manifest.reviewContribution();
        assertThat(contribution.delivers()).isEmpty();
        var item = descriptors().getFirst().kind();
        var extraCopy = new IntegrationManifest.ReviewContribution(
                contribution.observes(), contribution.raises(), Map.of(item, Set.of(CopyCapability.CONVERSATION)));
        var unsupported = FixtureIntegration.manifest(
                manifest.kind(), manifest.capabilities().declared(), extraCopy);

        assertThat(validator().validateContribution(unsupported))
                .containsExactly("Missing delivery capability: FEEDBACK_DELIVERY");
    }
}
