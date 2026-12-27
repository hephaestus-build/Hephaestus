package de.tum.cit.aet.hephaestus.architecture;

import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.BASE_PACKAGE;
import static de.tum.cit.aet.hephaestus.architecture.ConnectionFoldersArchTest.outermost;
import static de.tum.cit.aet.hephaestus.architecture.ConnectionFoldersArchTest.used;
import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaConstructor;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLocks;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.StoredCredentials;
import de.tum.cit.aet.hephaestus.connections.provider.WebhookSignatureVerifier;
import de.tum.cit.aet.hephaestus.platform.logging.CredentialMaskingCustomizer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.classfile.ClassFile;
import java.lang.classfile.constantpool.Utf8Entry;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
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
 * calls a provider. {@link ModuleBordersArchTest}: no other module writes the tables of Connections, and no lower one
 * reads them, except for the listed uses.
 */
class ConnectionsComponentsArchTest extends HephaestusArchitectureTest {
    private static final String CONNECTION = "connection";
    private static final String CLEANUP = "cleanup";
    private static final String WEBHOOK = "webhook";
    private static final String INBOX = "inbox";
    private static final String PROVIDER = "provider";

    /** What the parts decide, as plain code. It is no part of the picture, because it loads, stores and calls nothing. */
    private static final String RULES = "rules";

    /** Plain interfaces and values that other modules use too. The table names the parts that may use each of them. */
    private static final String CONTRACT = "contract";

    private static final Set<String> PARTS = Set.of(CONNECTION, CLEANUP, WEBHOOK, INBOX, PROVIDER, RULES, CONTRACT);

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
            Map.entry("Rules", RULES),
            Map.entry("Work", WORK),
            Map.entry("Mentor", "mentor"),
            Map.entry("Delivery", "delivery"),
            Map.entry("Instance", "operations"),
            Map.entry("Reviews", "reviews"),
            Map.entry("security configuration", ""),
            Map.entry("web app", "no class: web app"),
            Map.entry("provider", "no class: provider"));

    private static final List<Interface> INTERFACES = readInterfaces();

    /** The constant pool also has names that javac joined, inlined or put in a native query annotation. */
    @Test
    void shouldKeepEventHeaderNamesInsideConnections() throws IOException {
        var header = Pattern.compile(
                "(?i)hephaestus-(?:route|source-server|producer|slack-|github-|outline-)"
                        + "|x-(?:github-(?:event|delivery)|gitlab-(?:event|webhook|instance|token)|slack-(?:signature|request-timestamp))|outline-signature|x-hub-signature");
        var found = new TreeSet<String>();
        for (JavaClass type : classes) {
            if (ConnectionFoldersArchTest.inConnections(type)) continue;
            try (var bytes = type.getSource().orElseThrow().getUri().toURL().openStream()) {
                for (var entry : ClassFile.of().parse(bytes.readAllBytes()).constantPool()) {
                    if (!(entry instanceof Utf8Entry text)) continue;
                    String value = text.stringValue();
                    // The log masker must know the name of the secret it masks.
                    if (type.isEquivalentTo(CredentialMaskingCustomizer.class)
                            && value.equalsIgnoreCase("X-Gitlab-Token")) continue;
                    if (header.matcher(value).find()) found.add(type.getName());
                }
            }
        }
        assertThat(found).as("Use the sender and resources of ProviderEvent").isEmpty();
    }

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

    /** Only Connection compares a call with the connection that it began on. A client asks, and its caller gets the answer. */
    @Test
    void shouldLetOnlyConnectionSayThatTheConnectionEnded() {
        Set<String> saying = classes.stream()
                .filter(ConnectionFoldersArchTest::inConnections)
                .filter(type -> type.getAccessesFromSelf().stream()
                        .filter(access -> access.getTargetOwner().isEquivalentTo(ConnectionEndedException.class))
                        .anyMatch(access -> access.getName().equals(JavaConstructor.CONSTRUCTOR_NAME)))
                .map(ConnectionsComponentsArchTest::part)
                .collect(Collectors.toSet());
        assertThat(saying)
                .as("the parts of Connections that throw ConnectionEndedException")
                .containsExactly(CONNECTION);
    }

    @Test
    void shouldPutEachTypeInOneOfTheFivePartsOrInTheRulesOrTheContract() {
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
                        StoredCredentials.class.getName(),
                        WebhookSignatureVerifier.class.getName());
        assertThat(foreignUses(PROVIDER, sample))
                .containsExactlyInAnyOrder(ConnectionLocks.class.getName(), ConnectionRepository.class.getName());
        assertThat(foreignUses(WORK, sample))
                .containsExactlyInAnyOrder(
                        ConnectionRepository.class.getName(),
                        StoredCredentials.class.getName(),
                        WebhookSignatureVerifier.class.getName());
        assertThat(foreignUses("operations", sample)).hasSize(4);
    }

    /** Never constructed. The rules read which types it uses. */
    private record Sample(
            ConnectionLocks locks,
            ConnectionRepository repository,
            StoredCredentials credentials,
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
