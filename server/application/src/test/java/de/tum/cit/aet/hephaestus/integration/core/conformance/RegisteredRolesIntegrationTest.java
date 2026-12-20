package de.tum.cit.aet.hephaestus.integration.core.conformance;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.connections.integration.core.spi.TokenRefresher;
import de.tum.cit.aet.hephaestus.delivery.integration.core.spi.LineNoteWriter;
import de.tum.cit.aet.hephaestus.delivery.integration.core.spi.SummaryWriter;
import de.tum.cit.aet.hephaestus.integration.core.framework.IntegrationManifestRegistry;
import de.tum.cit.aet.hephaestus.integration.core.spi.Capability;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationManifest;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.SubjectParser;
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
        var suites =
                discoverSuites(IntegrationManifestContractTest.class, getClass().getPackageName());
        var inline = discoverSuites(InlineFeedbackContract.class, "de.tum.cit.aet.hephaestus.integration");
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
            if (kind.family() != IntegrationFamily.SUBMISSION
                    || !enabled.declaredCapabilities().isEmpty()) {
                assertThat(enabled.enabled())
                        .as("enabled contract fixture for %s", kind)
                        .isTrue();
            }
            assertThat(enabled.declaredCapabilities()).containsAll(registered.declaredCapabilities());
            for (var role : enabled.declaredCapabilities()) {
                switch (role) {
                    case WEBHOOK_INGEST ->
                        assertThat(suite).as("events for %s", kind).isInstanceOf(EventIntakeContract.class);
                    case TOKEN_REFRESH ->
                        assertThat(suite).as("tokens for %s", kind).isInstanceOf(TokenRefreshContract.class);
                    case FEEDBACK_DELIVERY ->
                        assertThat(suite).as("delivery for %s", kind).isInstanceOf(ScmManifestContractTest.class);
                    case INLINE_FEEDBACK ->
                        assertThat(inline)
                                .filteredOn(test -> test.kind() == kind)
                                .as("inline publication contract for %s", kind)
                                .hasSize(1);
                    default -> throw new AssertionError("Missing contract for " + role);
                }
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

    private static <T> List<T> discoverSuites(Class<T> base, String root) throws ReflectiveOperationException {
        var scan = new ClassPathScanningCandidateComponentProvider(false);
        scan.addIncludeFilter(new AssignableTypeFilter(base));
        var contracts = new ArrayList<T>();
        for (var candidate : scan.findCandidateComponents(root)) {
            var type = ClassUtils.resolveClassName(Objects.requireNonNull(candidate.getBeanClassName()), null);
            contracts.add(type.asSubclass(base).getDeclaredConstructor().newInstance());
        }
        return contracts;
    }
}
