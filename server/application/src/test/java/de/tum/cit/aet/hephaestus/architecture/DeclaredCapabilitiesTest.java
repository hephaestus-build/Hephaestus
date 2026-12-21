package de.tum.cit.aet.hephaestus.architecture;

import static com.tngtech.archunit.core.domain.JavaAccess.Predicates.target;
import static com.tngtech.archunit.core.domain.JavaAccess.Predicates.targetOwner;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.assignableTo;
import static com.tngtech.archunit.core.domain.properties.HasName.Predicates.name;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;

import com.tngtech.archunit.core.domain.JavaModifier;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionService;
import de.tum.cit.aet.hephaestus.connections.spi.Capability;
import de.tum.cit.aet.hephaestus.connections.spi.CapabilityImplementation;
import de.tum.cit.aet.hephaestus.work.spi.IntegrationManifest;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/**
 * What an adapter declares equals what its code does, for every adapter of this build. The server's start checks only
 * the adapters that an instance enables.
 */
class DeclaredCapabilitiesTest extends HephaestusArchitectureTest {

    /**
     * Incoming events are left out: a class cannot prove them, only a mapped path can. {@code
     * DeclaredWebhookRoutesIntegrationTest} compares that declaration with the running application.
     */
    @Test
    void shouldDeclareExactlyTheCapabilitiesThatTheCodeImplements() {
        var implementations = shipped(CapabilityImplementation.class);
        var implemented = Arrays.stream(IntegrationKind.values())
                .collect(Collectors.toMap(
                        Function.identity(),
                        kind -> implementations.stream()
                                .filter(implementation -> implementation.kind() == kind)
                                .map(CapabilityImplementation::capability)
                                .collect(Collectors.toSet())));

        var declared = manifests().entrySet().stream()
                .collect(Collectors.toMap(
                        Map.Entry::getKey,
                        entry -> entry.getValue().capabilities().declared().stream()
                                .filter(capability -> capability != Capability.WEBHOOK_INGEST)
                                .collect(Collectors.toSet())));

        assertThat(declared).isEqualTo(implemented);
    }

    /** Without this rule, an adapter can renew a token and neither implement nor declare it. */
    @Test
    void shouldRenewAStoredTokenOnlyInADeclaredImplementation() {
        noClasses()
                .that()
                .resideOutsideOfPackage("..hephaestus.connections..")
                .and()
                .areNotAssignableTo(CapabilityImplementation.class)
                .should()
                .callMethodWhere(
                        targetOwner(assignableTo(ConnectionService.class)).and(target(name("rotateBearerToken"))))
                .because("a renewal is a capability that the adapter's manifest declares")
                .check(classes);
    }

    @Test
    void shouldShowEveryDeclarationInTheUserGuide() throws IOException {
        var guide = Files.readString(Path.of("../../docs/user/integrations.mdx"));

        assertThat(guide)
                .as("docs/user/integrations.mdx § What each integration can do must hold this table")
                .contains(table());
    }

    private static String table() {
        var manifests = manifests();
        var table = new StringBuilder("| What Hephaestus can do |");
        manifests
                .values()
                .forEach(m -> table.append(' ').append(m.displayName()).append(" |"));
        table.append("\n| ---").append(" | ---".repeat(manifests.size())).append(" |\n");
        for (var capability : Capability.values()) {
            table.append("| ").append(label(capability)).append(" |");
            for (var manifest : manifests.values()) {
                var reason = manifest.capabilities().missing().get(capability);
                table.append(' ')
                        .append(reason == null ? "Yes" : "No. " + reason)
                        .append(" |");
            }
            table.append('\n');
        }
        return table.toString();
    }

    private static String label(Capability capability) {
        return switch (capability) {
            case CONNECT -> "Connect it to a workspace";
            case WEBHOOK_INGEST -> "Hear about changes as they happen";
            case TOKEN_REFRESH -> "Renew its own access";
            case FEEDBACK_DELIVERY -> "Post feedback on the work";
            case INLINE_FEEDBACK -> "Post feedback on a line";
            case MESSAGING -> "Write messages";
        };
    }

    private static Map<IntegrationKind, IntegrationManifest> manifests() {
        var manifests = new EnumMap<IntegrationKind, IntegrationManifest>(IntegrationKind.class);
        for (var manifest : shipped(IntegrationManifest.class)) manifests.put(manifest.kind(), manifest);
        assertThat(manifests).containsOnlyKeys(IntegrationKind.values());
        return manifests;
    }

    /**
     * An instance of every production class of {@code role}, also of those that a configuration switches off. The
     * instances have no state: these roles answer with constants.
     */
    private static <T> List<T> shipped(Class<T> role) {
        return classes.stream()
                .filter(type -> type.isAssignableTo(role)
                        && !type.isInterface()
                        && !type.getModifiers().contains(JavaModifier.ABSTRACT))
                .<T>map(type -> role.cast(mock(type.reflect(), CALLS_REAL_METHODS)))
                .toList();
    }
}
