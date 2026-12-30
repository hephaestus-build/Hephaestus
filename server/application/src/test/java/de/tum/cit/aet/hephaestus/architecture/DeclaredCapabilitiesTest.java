package de.tum.cit.aet.hephaestus.architecture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaModifier;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.Capability;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.CapabilityImplementation;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.actions.spi.InlineCommentWriter;
import de.tum.cit.aet.hephaestus.actions.spi.SummaryCommentWriter;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ReplaceToken;
import de.tum.cit.aet.hephaestus.connections.integrations.ConnectionStrategy;
import de.tum.cit.aet.hephaestus.connections.integrations.TokenRenewal;
import de.tum.cit.aet.hephaestus.connections.integrations.WebhookSignatureVerifier;
import de.tum.cit.aet.hephaestus.work.spi.IntegrationManifest;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * What an adapter declares equals what its code does, for every adapter of this build. The server's start checks only
 * the adapters that an instance enables.
 */
class DeclaredCapabilitiesTest extends HephaestusArchitectureTest {
    private static final String A_PERSON_ENTERS_THE_TOKEN = "ConnectionTokenReplacement";

    @Test
    void shouldDeclareExactlyTheCapabilitiesThatTheCodeImplements() {
        var implementations = shipped(CapabilityImplementation.class);
        assertThat(implementations)
                .extracting(CapabilityImplementation::kind)
                .isSubsetOf(manifests().keySet());
        var implemented = manifests().keySet().stream()
                .collect(Collectors.toMap(
                        Function.identity(),
                        kind -> implementations.stream()
                                .filter(implementation -> implementation.kind().equals(kind))
                                .map(CapabilityImplementation::capability)
                                .sorted()
                                .toList()));

        var declared = manifests().entrySet().stream()
                .collect(Collectors.toMap(
                        Map.Entry::getKey,
                        entry -> entry.getValue().capabilities().declared().stream()
                                .sorted()
                                .toList()));

        assertThat(implemented).as("one class for each declared capability").isEqualTo(declared);
    }

    /**
     * Consumers look up the interface, and the count above reads {@code capability()}. A class that implements two of
     * these interfaces answers for one of them only, and would hide a second writer.
     */
    @Test
    void shouldReportTheCapabilityOfEachInterfaceThatAClassImplements() {
        assertThat(reported(WebhookSignatureVerifier.class)).containsOnly(Capability.WEBHOOK_INGEST);
        assertThat(reported(TokenRenewal.class)).containsOnly(Capability.TOKEN_REFRESH);
        assertThat(reported(SummaryCommentWriter.class)).containsOnly(Capability.FEEDBACK_DELIVERY);
        assertThat(reported(InlineCommentWriter.class)).containsOnly(Capability.INLINE_FEEDBACK);
    }

    /**
     * {@code TokenRenewer} asks the {@link TokenRenewal} of the tool, and that interface declares the renewal. GitHub
     * stores no token: {@code GitHubAppTokenServiceTest} ties its renewal to the declaration.
     */
    @Test
    void shouldReplaceAStoredTokenOnlyForAPersonOrAsADeclaredRenewal() {
        var callers = classes.stream()
                .filter(type -> Stream.concat(
                                type.getMethodCallsFromSelf().stream(), type.getMethodReferencesFromSelf().stream())
                        .anyMatch(access -> access.getTargetOwner().isAssignableTo(ReplaceToken.class)
                                && access.getName().equals("replace")))
                .map(JavaClass::getSimpleName);

        assertThat(callers).containsExactlyInAnyOrder(A_PERSON_ENTERS_THE_TOKEN, "TokenRenewer");
    }

    /** The history, the warning and the open removals of a connection follow from a new credential only there. */
    @Test
    void shouldStoreACredentialInOnePlace() {
        var callers = classes.stream()
                .filter(type -> Stream.concat(
                                type.getMethodCallsFromSelf().stream(), type.getMethodReferencesFromSelf().stream())
                        .anyMatch(access -> access.getTargetOwner().isEquivalentTo(Connection.class)
                                && access.getName().equals("setCredentials")))
                .map(JavaClass::getSimpleName);

        // A connection that ends clears its own credential.
        assertThat(callers).containsExactlyInAnyOrder("StoreCredential", "Connection");
    }

    @Test
    void shouldShowEveryDeclarationInTheUserGuide() throws IOException {
        var guide = Files.readString(Path.of("../../docs/user/integrations.mdx"));

        assertThat(guide)
                .as("docs/user/integrations.mdx § What each integration can do must hold this table")
                .contains(table());
    }

    /** {@code RegisteredRolesIntegrationTest} ties the same tools to the {@code ConnectableTool} beans. */
    @Test
    void shouldShipOneConnectionStrategyForEachToolThatTheUserGuideNames() throws IOException {
        var kinds = shipped(ConnectionStrategy.class).stream()
                .map(ConnectionStrategy::kind)
                .sorted()
                .toList();
        assertThat(kinds)
                .containsExactlyElementsOf(manifests().keySet().stream()
                        .filter(kind -> kind.family() != IntegrationFamily.SUBMISSION)
                        .toList());
        var names = kinds.stream().map(IntegrationKind::displayName).toList();
        assertThat(Files.readString(Path.of("../../docs/user/integrations.mdx")))
                .contains("A workspace can connect " + String.join(", ", names.subList(0, names.size() - 1)) + ", and "
                        + names.getLast() + ".");
    }

    private static String table() {
        var manifests = manifests();
        var table = new StringBuilder("| What Hephaestus can do |");
        manifests
                .values()
                .forEach(m -> table.append(' ').append(m.kind().displayName()).append(" |"));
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
            case WEBHOOK_INGEST -> "Hear about changes as they happen";
            case TOKEN_REFRESH -> "Renew its own access";
            case FEEDBACK_DELIVERY -> "Post feedback on the work";
            case INLINE_FEEDBACK -> "Post feedback on a line";
            case MESSAGING -> "Write messages";
        };
    }

    private static Map<IntegrationKind, IntegrationManifest> manifests() {
        var manifests = new TreeMap<IntegrationKind, IntegrationManifest>();
        for (var manifest : shipped(IntegrationManifest.class)) {
            assertThat(manifests.put(manifest.kind(), manifest))
                    .as("one manifest for %s", manifest.kind())
                    .isNull();
        }
        return manifests;
    }

    /**
     * An instance of every production class of {@code role}, also of those that a configuration switches off. The
     * instances have no state: these roles answer with constants.
     */
    static <T> List<T> shipped(Class<T> role) {
        return classes.stream()
                .filter(type -> type.isAssignableTo(role)
                        && !type.isInterface()
                        && !type.getModifiers().contains(JavaModifier.ABSTRACT))
                .map(type -> instance(type, role))
                .toList();
    }

    private static List<Capability> reported(Class<? extends CapabilityImplementation> role) {
        return shipped(role).stream().map(CapabilityImplementation::capability).toList();
    }

    private static <T> T instance(JavaClass type, Class<T> role) {
        return role.cast(mock(type.reflect(), CALLS_REAL_METHODS));
    }
}
