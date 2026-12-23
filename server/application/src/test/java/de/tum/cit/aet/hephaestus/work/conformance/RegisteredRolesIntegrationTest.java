package de.tum.cit.aet.hephaestus.work.conformance;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.provider.Capability;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.work.registry.IntegrationManifestRegistry;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AssignableTypeFilter;
import org.springframework.util.ClassUtils;

/** Match the application's actual manifests to the suites JUnit runs, including adapters disabled in this profile. */
class RegisteredRolesIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private IntegrationManifestRegistry registry;

    @Test
    void shouldCoverEachRegisteredRole() throws ReflectiveOperationException {
        var suites =
                discoverSuites(IntegrationManifestContractTest.class, getClass().getPackageName());
        var inline = discoverSuites(InlineFeedbackContract.class, "de.tum.cit.aet.hephaestus");
        var deliveries =
                discoverSuites(InboundDeliveryContract.class, getClass().getPackageName());
        var listings = discoverSuites(ListingContract.class, "de.tum.cit.aet.hephaestus");
        assertThat(registry.registeredKinds()).containsExactlyInAnyOrder(IntegrationKind.values());
        assertThat(registry.connectableKinds())
                .as("a workspace can connect these tools, also when this instance turns one off")
                .containsExactlyInAnyOrder(
                        IntegrationKind.GITHUB, IntegrationKind.GITLAB, IntegrationKind.SLACK, IntegrationKind.OUTLINE);
        for (var kind : registry.registeredKinds()) {
            var registered = registry.manifestFor(kind).orElseThrow();
            var matches = suites.stream()
                    .filter(test -> test.manifest().getClass() == registered.getClass()
                            && test.manifest().kind() == kind)
                    .toList();
            assertThat(matches).as("manifest contract for %s", kind).hasSize(1);
            var suite = matches.getFirst();
            // The test fixture enables optional roles even when the running profile does not install their beans.
            var enabled = suite.manifest();
            if (kind.family() != IntegrationFamily.SUBMISSION
                    || !enabled.capabilities().declared().isEmpty()) {
                assertThat(enabled.enabled())
                        .as("enabled contract fixture for %s", kind)
                        .isTrue();
            }
            assertThat(enabled.capabilities()).isEqualTo(registered.capabilities());
            for (var role : enabled.capabilities().declared()) {
                switch (role) {
                    case WEBHOOK_INGEST -> {
                        assertThat(suite).as("events for %s", kind).isInstanceOf(EventIntakeContract.class);
                        assertThat(deliveries)
                                .filteredOn(test -> test.kind() == kind)
                                .as("inbound delivery contract for %s", kind)
                                .hasSize(1);
                        // An adapter that receives events keeps copies, so it must also know when to remove one.
                        assertThat(listings)
                                .filteredOn(test -> test.kind() == kind)
                                .as("listing contract for %s", kind)
                                .hasSize(1);
                    }
                    case FEEDBACK_DELIVERY ->
                        assertThat(suite).as("delivery for %s", kind).isInstanceOf(ScmManifestContractTest.class);
                    case INLINE_FEEDBACK ->
                        assertThat(inline)
                                .filteredOn(test -> test.kind() == kind)
                                .as("inline publication contract for %s", kind)
                                .hasSize(1);
                    // The adapter's own tests prove these. DeclaredCapabilitiesTest matches them to their
                    // implementation.
                    case CONNECT, TOKEN_REFRESH, MESSAGING -> {}
                }
            }
            if (!enabled.reviewContribution().observes().isEmpty()) {
                assertThat(suite).as("item reads for %s", kind).isInstanceOf(ItemReadContractTest.class);
                if (!enabled.capabilities().declared().contains(Capability.FEEDBACK_DELIVERY)) {
                    assertThat(suite).as("read-only source %s", kind).isInstanceOf(ReadOnlyManifestContractTest.class);
                }
            }
        }
    }

    private static <T> List<T> discoverSuites(Class<T> base, String root) throws ReflectiveOperationException {
        var scan = new ClassPathScanningCandidateComponentProvider(false);
        scan.addIncludeFilter(new AssignableTypeFilter(base));
        var contracts = new ArrayList<T>();
        for (var candidate : scan.findCandidateComponents(root)) {
            var type = ClassUtils.resolveClassName(Objects.requireNonNull(candidate.getBeanClassName()), null);
            var constructor = type.asSubclass(base).getDeclaredConstructor();
            // A test class is package-private, and the listing contract is implemented beside each sweep.
            constructor.setAccessible(true);
            contracts.add(constructor.newInstance());
        }
        return contracts;
    }
}
