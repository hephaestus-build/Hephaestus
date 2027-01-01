package de.tum.cit.aet.hephaestus.work.conformance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.IntegrationCatalog;
import de.tum.cit.aet.hephaestus.connections.integrations.AccessRule.AccessParameters;
import de.tum.cit.aet.hephaestus.connections.integrations.Integration;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Address;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemReads.ItemAccess;
import de.tum.cit.aet.hephaestus.connections.integrations.WebhookSignatureVerifier;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.work.registry.IntegrationManifestRegistry;
import de.tum.cit.aet.hephaestus.work.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import java.util.ArrayList;
import java.util.List;
import java.util.Map.Entry;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeSet;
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

    @Autowired
    private List<WebhookSignatureVerifier> verifiers;

    @Autowired
    private List<Integration<?, ?, ?, ?>> integrations;

    @Autowired
    private ItemDescriptorRegistry descriptors;

    @Test
    void shouldCoverEachRegisteredRole() throws ReflectiveOperationException {
        var suites = discoverSuites(
                        IntegrationManifestContractTest.class, getClass().getPackageName())
                .stream()
                .filter(suite -> !(suite instanceof FixtureManifestContractTest))
                .toList();
        var inline = discoverSuites(InlineFeedbackContract.class, "de.tum.cit.aet.hephaestus");
        var deliveries =
                discoverSuites(InboundDeliveryContract.class, getClass().getPackageName());
        var listings = discoverSuites(ListingContract.class, "de.tum.cit.aet.hephaestus");
        var work = discoverSuites(ToolWorkContract.class, "de.tum.cit.aet.hephaestus");
        assertThat(work)
                .as("one contract of the work API for each tool")
                .extracting(ToolWorkContract::kind)
                .containsExactlyInAnyOrderElementsOf(registry.registeredKinds());
        assertThat(registry.registeredKinds())
                .containsExactlyInAnyOrderElementsOf(
                        suites.stream().map(suite -> suite.manifest().kind()).toList());
        assertThat(tools.connectableKinds()).containsExactlyInAnyOrderElementsOf(registry.registeredKinds());
        for (var tool : tools.connectableKinds()) {
            registry.registeredKinds().stream().filter(tool::equals).forEach(tool::requireSameDeclaration);
        }
        for (var kind : registry.registeredKinds()) {
            var registered = registry.manifestFor(kind).orElseThrow();
            var matches = suites.stream()
                    .filter(test -> test.manifest().getClass() == registered.getClass()
                            && test.manifest().kind().equals(kind))
                    .toList();
            assertThat(matches).as("manifest contract for %s", kind).hasSize(1);
            var suite = matches.getFirst();
            var manifest = suite.manifest();
            if (verifiers.stream().anyMatch(verifier -> verifier.kind().equals(kind))) {
                assertThat(suite).as("events for %s", kind).isInstanceOf(EventIntakeContract.class);
                assertThat(deliveries)
                        .filteredOn(test -> test.kind().equals(kind))
                        .as("inbound delivery contract for %s", kind)
                        .hasSize(1);
                // An adapter that receives events keeps copies, so it must also know when to remove one.
                assertThat(listings)
                        .filteredOn(test -> test.kind().equals(kind))
                        .as("listing contract for %s", kind)
                        .hasSize(1);
            }
            boolean delivers = !manifest.reviewContribution().delivers().isEmpty();
            if (delivers) {
                assertThat(suite).as("delivery for %s", kind).isInstanceOf(ScmManifestContractTest.class);
                assertThat(inline)
                        .filteredOn(test -> test.kind().equals(kind))
                        .as("inline publication contract for %s", kind)
                        .hasSize(1);
            }
            if (!manifest.reviewContribution().observes().isEmpty()) {
                assertThat(suite).as("item reads for %s", kind).isInstanceOf(ItemReadContractTest.class);
                if (!delivers) {
                    assertThat(suite).as("read-only source %s", kind).isInstanceOf(ReadOnlyManifestContractTest.class);
                }
            }
        }
    }

    /** An open of an undeclared part has no permitted use, so a Check that rests on it is withheld. */
    @Test
    void shouldDeclareExactlyThePartsThatAReviewCanOpen() {
        assertThat(integrations)
                .extracting(Integration::provider)
                .containsExactlyInAnyOrderElementsOf(
                        registry.registeredKinds().stream().map(IntegrationKind::path).toList());
        var parts = integrations.stream()
                .map(integration -> integration.read().parts())
                .toList();
        var undeclared = new TreeSet<String>();
        for (var source : parts) undeclared.addAll(undeclared(source));
        assertThat(undeclared).as("parts that a Review can open without a source").isEmpty();

        // GitHub and GitLab share the sources of a change. A source needs one of them that reads it.
        var reads = parts.stream()
                .flatMap(source -> source.kinds().entrySet().stream())
                .toList();
        var unreadable = new TreeSet<String>();
        for (var read : reads) {
            var descriptor = descriptors.require(new ItemKind(read.getKey()));
            for (var declared : descriptor.reviewParts()) {
                boolean relation = declared.followFrom().isPresent();
                if (reads.stream()
                        .map(Entry::getValue)
                        .filter(kind -> kind.common().equals(read.getValue().common()))
                        .noneMatch(kind -> (relation ? kind.relations() : kind.parts()).containsKey(declared.part())))
                    unreadable.add(read.getKey() + " " + declared.part());
            }
        }
        assertThat(unreadable).as("sources that no tool can read").isEmpty();
    }

    private <A extends AccessParameters> List<String> undeclared(ItemParts<A> source) {
        ItemAccess<A> shared = mock();
        return source.kinds().entrySet().stream()
                .flatMap(kind -> kind.getValue().parts().keySet().stream()
                        .filter(part ->
                                descriptors.openedSources(kind.getKey(), part).isEmpty())
                        // A shared Review cannot open a restricted part.
                        .filter(part -> !source.restricted(
                                shared, new Address(kind.getKey(), "1", part, Optional.empty(), Optional.empty())))
                        .map(part -> kind.getKey() + " " + part))
                .toList();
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
