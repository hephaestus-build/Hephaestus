package de.tum.cit.aet.hephaestus.architecture;

import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.BASE_PACKAGE;
import static de.tum.cit.aet.hephaestus.architecture.ConnectionFoldersArchTest.outermost;
import static de.tum.cit.aet.hephaestus.architecture.ConnectionFoldersArchTest.providerFolder;
import static de.tum.cit.aet.hephaestus.architecture.ConnectionFoldersArchTest.used;
import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaConstructor;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionQueries;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.SourceCredentials;
import de.tum.cit.aet.hephaestus.connections.provider.WebhookSignatureVerifier;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * The parts of Connections and the only ways between them. {@code connections-interfaces.tsv} has one row for each
 * interface. Another part or another module uses a type of Connections only if a row lists the type and names that
 * part or module. {@link ModulithVerificationTest} decides which modules Connections itself uses.
 *
 * <p>A use counts when the class names the type or touches one of its members. A caller that gets a value and does
 * neither, for example because it only asks whether there is one, is not seen. For a type of a generated client, only a
 * touched member or a type in a signature counts.
 *
 * <p>Other tests hold the rest of the same picture. {@link ConnectionFoldersArchTest}: no provider uses another one, two
 * folders do not use each other, and no other module gets a credential. {@link ProviderClientsArchTest}: only an adapter
 * calls a provider. {@link TableOwnershipArchTest}: no other module reads the tables of Connections.
 */
class ConnectionsComponentsArchTest extends HephaestusArchitectureTest {
    private static final String CONNECTION = "connection";
    private static final String CLEANUP = "cleanup";
    private static final String WEBHOOK = "webhook";
    private static final String INBOX = "inbox";
    private static final String PROVIDER = "provider";

    private static final Set<String> PARTS = Set.of(CONNECTION, CLEANUP, WEBHOOK, INBOX, PROVIDER);

    private static final String WORK = "work";

    /** One row of the table. It permits either end to implement or call the types. */
    private record Interface(String name, Set<String> ends, Set<String> types) {
        boolean permits(String user, JavaClass type) {
            return ends.contains(user) && types.contains(type.getName());
        }
    }

    private static final Path TABLE = Path.of("src/test/resources/architecture/connections-interfaces.tsv");

    /** The names of the table and the packages. The web app and the provider use HTTP, so no class belongs to them. */
    private static final Map<String, String> PACKAGES = Map.ofEntries(
            Map.entry("Connection", CONNECTION),
            Map.entry("Provider Resource Cleanup", CLEANUP),
            Map.entry("Webhook Receiver", WEBHOOK),
            Map.entry("Event Inbox", INBOX),
            Map.entry("Provider Adapter", PROVIDER),
            Map.entry("Work", WORK),
            Map.entry("Mentor", "mentor"),
            Map.entry("Delivery", "delivery"),
            Map.entry("Reviews", "reviews"),
            Map.entry("security configuration", ""),
            Map.entry("web app", "no class: web app"),
            Map.entry("provider", "no class: provider"));

    private static final List<Interface> INTERFACES = readInterfaces();

    @Test
    void shouldUseOnlyTheInterfacesOfThePicture() {
        var found = new TreeSet<String>();
        for (JavaClass type : classes) {
            String part = part(type);
            foreignUses(part, type).forEach(use -> found.add(outermost(type).getName() + " -> " + use));
        }
        assertThat(found)
                .as(
                        "Another part or another module uses a type of Connections only through connections-interfaces.tsv. A new"
                                + " interface needs a decision about the picture, so do not add a type to pass this test")
                .isEmpty();
    }

    /** In the Provider Adapter, only the client says that the connection ended. Its caller can catch the answer. */
    @Test
    void shouldLetOnlyTheClientOfAnAdapterSayThatTheConnectionEnded() {
        Set<String> saying = classes.stream()
                .filter(type -> !providerFolder(type).isEmpty())
                .filter(type -> type.getAccessesFromSelf().stream()
                        .filter(access -> access.getTargetOwner().isEquivalentTo(ConnectionEndedException.class))
                        .anyMatch(access -> access.getName().equals(JavaConstructor.CONSTRUCTOR_NAME)))
                .map(type -> type.getPackageName().replace(BASE_PACKAGE + ".connections.provider.", ""))
                .collect(Collectors.toSet());
        assertThat(saying)
                .as("the packages of the adapters that throw ConnectionEndedException")
                .isNotEmpty()
                .allMatch(name -> name.matches("[a-z0-9]+\\.client"));
    }

    @Test
    void shouldPutEachTypeInOneOfTheFiveParts() {
        assertThat(classes.stream()
                        .filter(ConnectionFoldersArchTest::inConnections)
                        .filter(type -> !type.getSimpleName().equals("package-info"))
                        .map(ConnectionsComponentsArchTest::part)
                        .distinct())
                .containsExactlyInAnyOrderElementsOf(PARTS);
    }

    /** A type that crosses nowhere would permit a use that nobody decided about. */
    @Test
    void shouldNameNoTypeThatNobodyUses() {
        var unused = new TreeSet<String>();
        for (Interface line : INTERFACES) {
            for (String name : line.types()) {
                boolean crossed = classes.stream()
                        .filter(type ->
                                line.ends().contains(part(type)) && !part(type).equals(part(name)))
                        .anyMatch(type -> used(type).stream()
                                .anyMatch(use -> outermost(use).getName().equals(name)));
                if (!crossed) unused.add(line.name() + ": " + name);
            }
        }
        assertThat(unused).isEmpty();
    }

    /** An end that left the interface would keep the permission to use it. */
    @Test
    void shouldNameNoPartThatTakesNoPartInItsInterface() {
        var idle = new TreeSet<String>();
        for (Interface line : INTERFACES) {
            if (line.types().isEmpty()) continue;
            Set<String> active = line.types().stream()
                    .map(ConnectionsComponentsArchTest::part)
                    .collect(Collectors.toCollection(TreeSet::new));
            classes.stream()
                    .filter(type -> used(type).stream()
                            .map(ConnectionFoldersArchTest::outermost)
                            .anyMatch(use -> line.types().contains(use.getName())))
                    .map(ConnectionsComponentsArchTest::part)
                    .forEach(active::add);
            line.ends().stream()
                    .filter(end -> !active.contains(end))
                    .forEach(end -> idle.add(line.name() + ": " + end));
        }
        assertThat(idle).isEmpty();
    }

    @Test
    void shouldRefuseAUseThatThePictureDoesNotHave() {
        JavaClass sample = classesWithTests.get(Sample.class);
        assertThat(foreignUses(INBOX, sample))
                .containsExactlyInAnyOrder(
                        ConnectionRepository.class.getName(),
                        SourceCredentials.class.getName(),
                        WebhookSignatureVerifier.class.getName());
        assertThat(foreignUses(PROVIDER, sample))
                .containsExactlyInAnyOrder(ConnectionQueries.class.getName(), ConnectionRepository.class.getName());
        assertThat(foreignUses(WORK, sample))
                .containsExactlyInAnyOrder(
                        ConnectionRepository.class.getName(),
                        SourceCredentials.class.getName(),
                        WebhookSignatureVerifier.class.getName());
        assertThat(foreignUses("operations", sample)).hasSize(4);
    }

    /** Never constructed. The rules read which types it uses. */
    private record Sample(
            ConnectionQueries queries,
            ConnectionRepository repository,
            SourceCredentials credentials,
            WebhookSignatureVerifier verifier) {}

    private static List<Interface> readInterfaces() {
        try (var lines = Files.lines(TABLE)) {
            return lines.filter(line -> !line.startsWith("#"))
                    .skip(1)
                    .map(line -> line.split("\t", -1))
                    .map(cells -> new Interface(
                            cells[0],
                            Stream.concat(names(cells[1]), names(cells[2]))
                                    .map(name -> Objects.requireNonNull(PACKAGES.get(name), name))
                                    .collect(Collectors.toSet()),
                            names(cells[3])
                                    .filter(name -> !name.equals("-"))
                                    .map(name -> BASE_PACKAGE + ".connections." + name)
                                    .collect(Collectors.toSet())))
                    .toList();
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    private static Stream<String> names(String cell) {
        return Stream.of(cell.split(", "));
    }

    /** The types of another part that {@code type} may not use while it belongs to {@code part}. */
    private static Set<String> foreignUses(String part, JavaClass type) {
        var found = new TreeSet<String>();
        for (JavaClass use : used(type)) {
            JavaClass target = outermost(use);
            if (part(target).equals(part) || INTERFACES.stream().anyMatch(line -> line.permits(part, target))) continue;
            found.add(target.getName());
        }
        return found;
    }

    /** The part of Connections, or else the module: the first package below the base package. */
    private static String part(JavaClass type) {
        return part(type.getPackageName());
    }

    private static String part(String name) {
        if (!name.startsWith(BASE_PACKAGE + ".")) return "";
        String path = name.substring(BASE_PACKAGE.length() + 1);
        return Stream.of(path.replaceFirst("^connections\\.", "").split("\\.", 2))
                .findFirst()
                .orElseThrow();
    }
}
