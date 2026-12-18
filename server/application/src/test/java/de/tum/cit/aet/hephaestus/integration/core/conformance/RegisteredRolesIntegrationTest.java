package de.tum.cit.aet.hephaestus.integration.core.conformance;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.integration.core.framework.IntegrationManifestRegistry;
import de.tum.cit.aet.hephaestus.integration.core.spi.Capability;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationManifest;
import de.tum.cit.aet.hephaestus.integration.core.spi.LineNoteWriter;
import de.tum.cit.aet.hephaestus.integration.core.spi.SubjectParser;
import de.tum.cit.aet.hephaestus.integration.core.spi.SummaryWriter;
import de.tum.cit.aet.hephaestus.integration.core.spi.TokenRefresher;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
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
    private List<SummaryWriter> summaries;

    @Autowired
    private List<LineNoteWriter> lines;

    @Autowired
    private List<SubjectParser> parsers;

    @Autowired
    private List<TokenRefresher> refreshers;

    @Test
    void shouldCoverEachRegisteredRoleAndRejectUndeclaredWriters() throws ReflectiveOperationException {
        var suites = discoverSuites();
        assertThat(registry.registeredKinds()).containsExactlyInAnyOrder(IntegrationKind.values());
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
            assertThat(enabled.declaredCapabilities()).containsAll(registered.declaredCapabilities());
            for (var role : enabled.declaredCapabilities()) {
                var required = switch (role) {
                    case WEBHOOK_INGEST -> EventIntakeContract.class;
                    case TOKEN_REFRESH -> TokenRefreshContract.class;
                    case FEEDBACK_DELIVERY, INLINE_FEEDBACK -> ScmManifestContractTest.class;
                };
                assertThat(suite).as("%s contract for %s", role, kind).isInstanceOf(required);
            }
            if (!enabled.reviewContribution().observes().isEmpty()) {
                assertThat(suite).as("item reads for %s", kind).isInstanceOf(ItemReadContractTest.class);
                if (!enabled.declaredCapabilities().contains(Capability.FEEDBACK_DELIVERY)) {
                    assertThat(suite).as("read-only source %s", kind).isInstanceOf(ReadOnlyManifestContractTest.class);
                }
            }
            for (var role : Capability.values()) {
                checkBinding(registered, role);
            }
        }
    }

    private void checkBinding(IntegrationManifest manifest, Capability role) {
        var kind = manifest.kind();
        long count = switch (role) {
            case WEBHOOK_INGEST ->
                parsers.stream().filter(parser -> parser.kind() == kind).count();
            case TOKEN_REFRESH ->
                refreshers.stream()
                        .filter(refresher -> refresher.kind() == kind)
                        .count();
            case FEEDBACK_DELIVERY ->
                summaries.stream().filter(writer -> writer.kind() == kind).count();
            case INLINE_FEEDBACK ->
                lines.stream().filter(writer -> writer.kind() == kind).count();
        };
        if (!manifest.declaredCapabilities().contains(role)) {
            assertThat(count).as("undeclared %s for %s", role, kind).isZero();
        } else if (manifest.enabled()) {
            assertThat(count).as("implementation of %s for %s", role, kind).isOne();
        }
    }

    private static List<IntegrationManifestContractTest> discoverSuites() throws ReflectiveOperationException {
        var base = IntegrationManifestContractTest.class;
        var scan = new ClassPathScanningCandidateComponentProvider(false);
        scan.addIncludeFilter(new AssignableTypeFilter(base));
        var contracts = new ArrayList<IntegrationManifestContractTest>();
        for (var candidate : scan.findCandidateComponents(base.getPackageName())) {
            var type = ClassUtils.resolveClassName(Objects.requireNonNull(candidate.getBeanClassName()), null);
            contracts.add(type.asSubclass(base).getDeclaredConstructor().newInstance());
        }
        return contracts;
    }
}
