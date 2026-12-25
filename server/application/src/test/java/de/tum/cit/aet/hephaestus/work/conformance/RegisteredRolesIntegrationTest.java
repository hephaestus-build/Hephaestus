package de.tum.cit.aet.hephaestus.work.conformance;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.Capability;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.IntegrationCatalog;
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

    @Autowired
    private IntegrationCatalog tools;

    @Test
    void shouldCoverEachRegisteredRole() throws ReflectiveOperationException {
        var contracts = discoverContracts(
                IntegrationManifestContractTest.class,
                InlineFeedbackContract.class,
                InboundDeliveryContract.class,
                ListingContract.class);
        var suites = only(IntegrationManifestContractTest.class, contracts);
        var inline = only(InlineFeedbackContract.class, contracts);
        var deliveries = only(InboundDeliveryContract.class, contracts);
        var listings = only(ListingContract.class, contracts);
        assertThat(registry.registeredKinds()).containsExactlyInAnyOrder(IntegrationKind.values());
        assertThat(tools.connectableKinds())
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
            var manifest = suite.manifest();
            for (var role : manifest.capabilities().declared()) {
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
                    case TOKEN_REFRESH, MESSAGING -> {}
                }
            }
            if (!manifest.reviewContribution().observes().isEmpty()) {
                assertThat(suite).as("item reads for %s", kind).isInstanceOf(ItemReadContractTest.class);
                if (!manifest.capabilities().declared().contains(Capability.FEEDBACK_DELIVERY)) {
                    assertThat(suite).as("read-only source %s", kind).isInstanceOf(ReadOnlyManifestContractTest.class);
                }
            }
        }
    }

    private static <T> List<T> only(Class<T> base, List<Object> contracts) {
        return contracts.stream().filter(base::isInstance).map(base::cast).toList();
    }

    /** One scan of the test classes for all contracts: it reads a file for each class. */
    private static List<Object> discoverContracts(Class<?>... bases) throws ReflectiveOperationException {
        var scan = new ClassPathScanningCandidateComponentProvider(false);
        scan.setResourcePattern("**/*Test.class");
        for (var base : bases) scan.addIncludeFilter(new AssignableTypeFilter(base));
        var contracts = new ArrayList<>();
        for (var candidate : scan.findCandidateComponents("de.tum.cit.aet.hephaestus")) {
            var type = ClassUtils.resolveClassName(Objects.requireNonNull(candidate.getBeanClassName()), null);
            var constructor = type.getDeclaredConstructor();
            // A test class is package-private, and the listing contract is implemented beside each sweep.
            constructor.setAccessible(true);
            contracts.add(constructor.newInstance());
        }
        return contracts;
    }
}
