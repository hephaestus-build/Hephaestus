package de.tum.cit.aet.hephaestus.context.entities.items.conformance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.IntegrationCatalog;
import de.tum.cit.aet.hephaestus.context.connections.integrations.AccessRule.AccessParameters;
import de.tum.cit.aet.hephaestus.context.connections.integrations.AccessRule.Reader;
import de.tum.cit.aet.hephaestus.context.connections.integrations.AccessRule.Request;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionVersion;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Address;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemReads;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemReads.Grants;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemReads.Source;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PartType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookSignatureVerifier;
import de.tum.cit.aet.hephaestus.context.entities.items.ReviewPart;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.IntegrationManifestRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkRead;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AssignableTypeFilter;
import org.springframework.test.context.TestPropertySource;
import org.springframework.util.ClassUtils;

/** Match the application's actual manifests to the suites JUnit runs. The test profile turns Outline off. */
@TestPropertySource(properties = "hephaestus.integration.outline.enabled=true")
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
        assertThat(discoverSuites(ActionsContract.class, "de.tum.cit.aet.hephaestus"))
                .as("one contract of the actions for each tool that declares one")
                .extracting(suite -> suite.kind().path())
                .containsExactlyInAnyOrderElementsOf(integrations.stream()
                        .filter(tool -> !tool.actions().isEmpty())
                        .map(Integration::provider)
                        .toList());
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
                .containsExactlyInAnyOrderElementsOf(registry.registeredKinds().stream()
                        .map(IntegrationKind::path)
                        .toList());
        assertThat(integrations).allSatisfy(tool -> {
            assertThat(tool.read()).isInstanceOf(WorkRead.class);
            var reader = (WorkRead<?>) tool.read();
            assertThat(reader.pins()).isNotNull();
            assertThat(reader.permissions()).isNotNull();
        });
        var parts = integrations.stream()
                .map(integration -> integration.read().parts())
                .toList();
        var undeclared = new TreeSet<String>();
        for (var source : parts) undeclared.addAll(undeclared(source));
        assertThat(undeclared)
                .as("parts that a Review can open without a source")
                .isEmpty();

        var unreadable = new TreeSet<String>();
        for (var source : parts) {
            for (var read : source.kinds().entrySet()) {
                var descriptor = reviewed(read.getKey()).orElse(null);
                if (descriptor == null) continue;
                for (var declared : descriptor.reviewParts()) {
                    var kind = read.getValue();
                    boolean readable = declared.followFrom().isPresent()
                            ? kind.relations().containsKey(declared.part())
                            : declared.part().equals(ReviewPart.VERSIONS)
                                    || PartType.find(declared.part())
                                            .filter(kind.parts()::containsKey)
                                            .isPresent();
                    if (!readable) unreadable.add(read.getKey() + " " + declared.part());
                }
            }
        }
        assertThat(unreadable).as("sources the declaring tool cannot read").isEmpty();
    }

    /** Empty for a kind that no Review starts at, so that none opens a source of it. */
    private Optional<ItemDescriptor> reviewed(String kind) {
        return descriptors.descriptorFor(new ItemKind(kind)).filter(ItemDescriptor::reviewable);
    }

    private <A extends AccessParameters> List<String> undeclared(ItemParts<A> source) {
        return source.kinds().entrySet().stream()
                .filter(kind -> reviewed(kind.getKey()).isPresent())
                .flatMap(kind -> kind.getValue().parts().keySet().stream()
                        .filter(part -> descriptors
                                .openedSources(kind.getKey(), part.wire())
                                .isEmpty())
                        // A shared Review cannot open a restricted part.
                        .filter(part -> !restricted(
                                source, Address.item(kind.getKey(), "1").parts(part)))
                        .map(part -> kind.getKey() + " " + part.wire()))
                .toList();
    }

    private static <A extends AccessParameters> boolean restricted(ItemParts<A> parts, Address address) {
        Grants grants = mock();
        when(grants.check(any()))
                .thenReturn(new Reader(1, 1, 0, "https://tool.example", new ConnectionVersion(1, 1), Set.of()));
        when(grants.liveRestriction(any(), any())).thenReturn(Optional.empty());
        A parameters = mock();
        when(parameters.workspaceId()).thenReturn(1L);
        when(parameters.connectionId()).thenReturn(1L);
        // Only a read can issue an access, and the access ends with it.
        Source<Boolean, Boolean, A> read = mock();
        when(read.list(any(), anyInt(), anyInt()))
                .thenAnswer(call -> List.of(parts.restricted(call.getArgument(0), address)));
        return new ItemReads<>(grants, (reader, request) -> parameters, read)
                .list(
                        new Request(
                                "REVIEW",
                                Set.of(address.partType().orElseThrow().wire())),
                        0,
                        1)
                .getFirst();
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
