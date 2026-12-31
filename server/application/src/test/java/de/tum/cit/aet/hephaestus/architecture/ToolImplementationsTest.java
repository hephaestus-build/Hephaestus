package de.tum.cit.aet.hephaestus.architecture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaModifier;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.actions.spi.InlineCommentWriter;
import de.tum.cit.aet.hephaestus.actions.spi.SummaryCommentWriter;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ReplaceToken;
import de.tum.cit.aet.hephaestus.connections.contract.EventHandler;
import de.tum.cit.aet.hephaestus.connections.integrations.ConnectionStrategy;
import de.tum.cit.aet.hephaestus.connections.integrations.TokenRenewal;
import de.tum.cit.aet.hephaestus.connections.integrations.WebhookSignatureVerifier;
import de.tum.cit.aet.hephaestus.connections.integrations.github.client.InstallationTokens;
import de.tum.cit.aet.hephaestus.work.spi.CopyCapability;
import de.tum.cit.aet.hephaestus.work.spi.IntegrationManifest;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/** What each tool can do follows from its classes, also those of a tool that an instance does not turn on. */
class ToolImplementationsTest extends HephaestusArchitectureTest {
    private static final String A_PERSON_ENTERS_THE_TOKEN = "ConnectionTokenReplacement";

    /** Delivery refuses to choose between two writers, so a second class stops an action as a missing one does. */
    @Test
    void shouldHaveOneClassForEachThingThatAToolCanDo() {
        var manifests = manifests();
        assertThat(manifests.keySet())
                .containsAll(oneClassEach(WebhookSignatureVerifier.class, WebhookSignatureVerifier::kind))
                .containsAll(oneClassEach(TokenRenewal.class, TokenRenewal::kind));
        assertThat(oneClassEach(SummaryCommentWriter.class, SummaryCommentWriter::kind))
                .isEqualTo(delivering(CopyCapability.SUMMARY));
        assertThat(oneClassEach(InlineCommentWriter.class, InlineCommentWriter::kind))
                .isEqualTo(delivering(CopyCapability.LINE_NOTE));
        assertThat(delivering(CopyCapability.CONVERSATION))
                .as("no writer posts a conversation on the work")
                .isEmpty();
    }

    @Test
    void shouldHandleEventsOnlyOfAToolWithAManifest() {
        assertThat(manifests().keySet().stream().map(IntegrationKind::path))
                .containsAll(shipped(EventHandler.class).stream()
                        .map(EventHandler::tool)
                        .collect(Collectors.toSet()));
    }

    /**
     * {@code TokenRenewer} asks the {@link TokenRenewal} of the tool. GitHub stores no token.
     */
    @Test
    void shouldReplaceAStoredTokenOnlyForAPersonOrAsARenewal() {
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
    void shouldAnswerInTheUserGuideWhatTheClassesOfEachToolCanDo() throws IOException {
        var renewing = new TreeSet<>(oneClassEach(TokenRenewal.class, TokenRenewal::kind));
        if (!shipped(InstallationTokens.class).isEmpty()) renewing.add(IntegrationKind.GITHUB);

        assertThat(answers())
                .isEqualTo(Map.of(
                        "Hear about changes as they happen",
                        oneClassEach(WebhookSignatureVerifier.class, WebhookSignatureVerifier::kind),
                        "Renew its own access",
                        renewing,
                        "Post feedback on the work",
                        oneClassEach(SummaryCommentWriter.class, SummaryCommentWriter::kind),
                        "Post feedback on a line",
                        oneClassEach(InlineCommentWriter.class, InlineCommentWriter::kind),
                        "Write messages",
                        Set.of(IntegrationKind.SLACK)));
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

    /** The table in docs/user/integrations.mdx: for each thing that Hephaestus can do, the tools with the answer Yes. */
    private static Map<String, Set<IntegrationKind>> answers() throws IOException {
        var kinds = List.copyOf(manifests().keySet());
        var rows = Files.readAllLines(Path.of("../../docs/user/integrations.mdx")).stream()
                .dropWhile(line -> !line.startsWith("| What Hephaestus can do |"))
                .takeWhile(line -> line.startsWith("|"))
                .map(line -> List.of(line.substring(2, line.length() - 2).split(" \\| ")))
                .toList();
        assertThat(rows.getFirst().stream().skip(1))
                .containsExactlyElementsOf(
                        kinds.stream().map(IntegrationKind::displayName).toList());
        var answers = new HashMap<String, Set<IntegrationKind>>();
        for (var row : rows.subList(2, rows.size())) {
            assertThat(row).hasSize(kinds.size() + 1);
            var yes = new HashSet<IntegrationKind>();
            for (int tool = 0; tool < kinds.size(); tool++) {
                String answer = row.get(tool + 1);
                if (answer.equals("Yes")) yes.add(kinds.get(tool));
                else assertThat(answer).as("a no says why").matches("No\\. .+");
            }
            answers.put(row.getFirst(), yes);
        }
        return answers;
    }

    private static <T> Set<IntegrationKind> oneClassEach(Class<T> role, Function<T, IntegrationKind> tool) {
        var kinds = shipped(role).stream().map(tool).toList();
        assertThat(kinds).as(role.getSimpleName()).isNotEmpty().doesNotHaveDuplicates();
        return Set.copyOf(kinds);
    }

    private static Set<IntegrationKind> delivering(CopyCapability copy) {
        return manifests().values().stream()
                .filter(manifest -> manifest.reviewContribution().delivers().values().stream()
                        .anyMatch(copies -> copies.contains(copy)))
                .map(IntegrationManifest::kind)
                .collect(Collectors.toSet());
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

    private static <T> T instance(JavaClass type, Class<T> role) {
        return role.cast(mock(type.reflect(), CALLS_REAL_METHODS));
    }
}
