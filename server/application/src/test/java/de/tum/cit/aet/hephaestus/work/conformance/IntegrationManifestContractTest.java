package de.tum.cit.aet.hephaestus.work.conformance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.Capability;
import de.tum.cit.aet.hephaestus.connections.contract.Connections;
import de.tum.cit.aet.hephaestus.connections.contract.EventHandler;
import de.tum.cit.aet.hephaestus.connections.inbox.EventTypeKey;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.registry.IntegrationFrameworkBootstrap;
import de.tum.cit.aet.hephaestus.work.registry.IntegrationManifestRegistry;
import de.tum.cit.aet.hephaestus.work.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.work.registry.ReviewContractValidator;
import de.tum.cit.aet.hephaestus.work.spi.CopyCapability;
import de.tum.cit.aet.hephaestus.work.spi.IntegrationManifest;
import de.tum.cit.aet.hephaestus.work.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.work.spi.WorkType;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/** Subclasses supply manifests and descriptors; inherited assertions exercise {@link ReviewContractValidator} rather than duplicating its rules. */
abstract class IntegrationManifestContractTest extends BaseUnitTest {

    /** The manifest under test, constructed as production constructs it. */
    protected abstract IntegrationManifest manifest();

    /** Descriptors for every kind the manifest observes. Empty when it contributes nothing. */
    protected abstract List<ItemDescriptor> descriptors();

    @Test
    void identifiesItself() {
        IntegrationManifest manifest = manifest();
        assertThat(manifest.kind())
                .as("every manifest names the integration it describes")
                .isNotNull();
        assertThat(manifest.reviewContribution())
                .as("a contribution of none() is a declaration; null is an omission")
                .isNotNull();
    }

    @Test
    void satisfiesTheReviewContractTheBootstrapEnforces() {
        List<String> violations = validator().validateContribution(manifest());

        assertThat(violations)
                .as("this manifest would fail boot validation on an instance that enables it")
                .isEmpty();
    }

    @Test
    void declaresDescriptorsThatSatisfyTheirOwnContract() {
        List<String> violations = validator().validateDescriptors();

        assertThat(violations)
                .as("the descriptors this manifest observes are themselves well-formed")
                .isEmpty();
    }

    @Test
    void spendsEveryDeliveryCapabilityItDeclares() {
        IntegrationManifest manifest = manifest();
        Set<CopyCapability> lanes = manifest.reviewContribution().delivers().values().stream()
                .flatMap(Set::stream)
                .collect(Collectors.toUnmodifiableSet());

        if (manifest.capabilities().declared().contains(Capability.FEEDBACK_DELIVERY)) {
            assertThat(lanes)
                    .as("%s declares FEEDBACK_DELIVERY but names no item it would deliver" + " to", manifest.kind())
                    .containsAnyOf(CopyCapability.SUMMARY, CopyCapability.CONVERSATION);
        }
        if (manifest.capabilities().declared().contains(Capability.INLINE_FEEDBACK)) {
            assertThat(lanes)
                    .as("%s declares INLINE_FEEDBACK but names no item it would anchor them" + " to", manifest.kind())
                    .contains(CopyCapability.LINE_NOTE);
        }
    }

    @Test
    void shouldNameOneTypeForEachKindOfWorkThatTheToolHas() {
        var manifest = manifest();
        assertThat(manifest.workTypes())
                .extracting(WorkType::kind)
                .containsExactlyInAnyOrderElementsOf(Stream.concat(
                                manifest.reviewContribution().observes().stream(), manifest.submittedKinds().stream())
                        .collect(Collectors.toSet()));
        assertThat(manifest.workTypes()).extracting(WorkType::code).doesNotHaveDuplicates();
    }

    @Test
    void shouldDeclarePlacesAndActivitiesThatTheServerStartsWith() {
        var kind = manifest().kind();
        var off = Map.of(kind.path(), new Connections.Tool(false, kind.family().name(), kind.displayName()));

        assertThatCode(
                        new IntegrationFrameworkBootstrap(
                                        new IntegrationManifestRegistry(List.of(manifest())),
                                        () -> off,
                                        List.of(),
                                        validator())::validate)
                .doesNotThrowAnyException();
    }

    final ReviewContractValidator validator() {
        var manifest = manifest();
        List<EventHandler> handlers = manifest.reviewContribution().raises().values().stream()
                .flatMap(Set::stream)
                .distinct()
                .map(name -> FixtureIntegration.handler(new EventTypeKey(manifest.kind(), name)))
                .toList();
        return new ReviewContractValidator(new ItemDescriptorRegistry(descriptors()), handlers);
    }
}
