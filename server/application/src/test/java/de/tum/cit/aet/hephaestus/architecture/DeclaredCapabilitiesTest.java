package de.tum.cit.aet.hephaestus.architecture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;

import com.tngtech.archunit.core.domain.JavaClass;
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
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/**
 * What an adapter declares equals what its code does, for every adapter of this build. The server's start checks only
 * the adapters that an instance enables.
 */
class DeclaredCapabilitiesTest extends HephaestusArchitectureTest {
    private static final Set<String> A_PERSON_ENTERS_THE_TOKEN =
            Set.of("PatWorkspaceService", "OutlineConnectionAdminService");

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
                                .sorted()
                                .toList()));

        var declared = manifests().entrySet().stream()
                .collect(Collectors.toMap(
                        Map.Entry::getKey,
                        entry -> entry.getValue().capabilities().declared().stream()
                                .filter(capability -> capability != Capability.WEBHOOK_INGEST)
                                .sorted()
                                .toList()));

        assertThat(implemented).as("one class for each declared capability").isEqualTo(declared);
    }

    /**
     * Every other class that replaces a stored token renews it, and must say so. GitHub stores no token:
     * {@code GitHubAppTokenServiceTest} ties its renewal to the declaration.
     */
    @Test
    void shouldReplaceAStoredTokenOnlyForAPersonOrAsADeclaredRenewal() {
        var callers = classes.stream()
                .filter(type -> type.getMethodCallsFromSelf().stream()
                        .anyMatch(call -> call.getTargetOwner().isAssignableTo(ConnectionService.class)
                                && call.getName().equals("rotateBearerToken")))
                .filter(type -> !A_PERSON_ENTERS_THE_TOKEN.contains(type.getSimpleName()))
                .toList();

        assertThat(callers).isNotEmpty().allSatisfy(type -> {
            assertThat(type.isAssignableTo(CapabilityImplementation.class))
                    .as(type.getName())
                    .isTrue();
            assertThat(instance(type, CapabilityImplementation.class).capability())
                    .as(type.getName())
                    .isEqualTo(Capability.TOKEN_REFRESH);
        });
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
                .map(type -> instance(type, role))
                .toList();
    }

    private static <T> T instance(JavaClass type, Class<T> role) {
        return role.cast(mock(type.reflect(), CALLS_REAL_METHODS));
    }
}
