package de.tum.cit.aet.hephaestus.architecture;

import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;
import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.BASE_PACKAGE;
import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaAccess;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaFieldAccess.AccessType;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.core.domain.JavaModifier;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * What each folder of Connections is for. The base package, {@code access} and {@code event} are for callers, and
 * {@code spi} is for the modules that implement a part of a connection. {@code provider.<name>} is for the code of one
 * provider. The other folders are hidden. A list holds what does not fit yet, and it only gets shorter.
 */
class ConnectionFoldersArchTest extends HephaestusArchitectureTest {
    private static final String CONNECTIONS = BASE_PACKAGE + ".connections";
    private static final String PROVIDER = CONNECTIONS + ".provider";
    private static final String BASE = "(base)";

    /** The folders for callers, each with the folders of Connections that it may use. */
    private static final Map<String, Set<String>> CALLED =
            Map.of(BASE, Set.of(), "access", Set.of(BASE), "event", Set.of(BASE));

    private static final Map<String, Set<String>> PUBLISHED = Map.of(
            BASE,
            CALLED.get(BASE),
            "access",
            CALLED.get("access"),
            "event",
            CALLED.get("event"),
            "spi",
            Set.of(BASE, "event"));

    private static final Pattern PROVIDER_NAME = Pattern.compile(
            Arrays.stream(IntegrationKind.values()).map(Enum::name).collect(Collectors.joining("|")),
            Pattern.CASE_INSENSITIVE);

    private static final Pattern PROVIDER_BEFORE_WORKSPACE =
            Pattern.compile("(?:GitHub|GitLab|Slack|Outline|Figma)Workspace");

    @Test
    void shouldLetOtherModulesImplementTheInterfacesOfSpiAndNoOthers() {
        var found = new TreeSet<String>();
        for (JavaClass type : connections()) {
            String folder = folder(type);
            if (!type.isInterface() || type.isAnnotation() || !PUBLISHED.containsKey(folder)) continue;
            var outside = type.getAllSubclasses().stream()
                    .filter(implementation -> !inConnections(implementation))
                    .map(JavaClass::getName)
                    .toList();
            if (CALLED.containsKey(folder)) {
                outside.forEach(name -> found.add(name + " implements " + type.getName()));
            } else if (outside.isEmpty()
                    && type.getEnclosingClass().isEmpty()
                    && !type.getSimpleName().equals("package-info")) {
                found.add(type.getName() + " has no implementation outside Connections");
            }
        }
        LegacyBoundaryBaseline.assertMatches(
                "connection-ports",
                found,
                "An interface that another module implements belongs in connections.spi, and every other published"
                        + " interface does not");
    }

    @Test
    void shouldLetAPublishedFolderUseOnlyTheFoldersBelowIt() {
        var found = new TreeSet<String>();
        for (JavaClass type : connections()) {
            var allowed = PUBLISHED.get(folder(type));
            if (allowed == null) continue;
            for (JavaClass used : used(type)) {
                if (!folder(used).equals(folder(type)) && !allowed.contains(folder(used))) {
                    found.add(LegacyBoundaryBaseline.counted(type, used));
                }
            }
        }
        LegacyBoundaryBaseline.assertMatches(
                "connection-published-uses",
                found,
                "A published type of Connections shows neither a hidden type nor, outside connections.access, a"
                        + " credential");
    }

    @Test
    void shouldNameNoProviderInAPublishedTypeOfTheCore() {
        var found = new TreeSet<String>();
        for (JavaClass type : connections()) {
            if (!PUBLISHED.containsKey(folder(type))) continue;
            Stream.concat(
                            Stream.of(type.getSimpleName()),
                            type.getMembers().stream()
                                    .filter(member -> !member.getModifiers().contains(JavaModifier.PRIVATE))
                                    .filter(member -> !member.getModifiers().contains(JavaModifier.SYNTHETIC))
                                    .map(member -> member.getName()))
                    .filter(name -> PROVIDER_NAME.matcher(name).find())
                    .forEach(name -> found.add(type.getName() + " names " + name));
        }
        LegacyBoundaryBaseline.assertMatches(
                "connection-published-providers",
                found,
                "Only connections.provider.<name> names a provider. Ask its adapter, or let the adapter declare it");
    }

    @Test
    void shouldLetNoProviderUseAnother() {
        slices().matching(PROVIDER + ".(*)..").should().notDependOnEachOther().check(classes);
    }

    @Test
    void shouldOpenTheFolderOfAProviderOnlyToTheCodeOfThatProvider() {
        var found = new TreeSet<String>();
        for (JavaClass type : classes) {
            for (JavaClass used : used(type)) {
                String name = providerFolder(used);
                if (!name.isEmpty() && !(type.getPackageName() + ".").contains("." + name + ".")) {
                    found.add(LegacyBoundaryBaseline.counted(type, used));
                }
            }
        }
        LegacyBoundaryBaseline.assertMatches(
                "connection-provider-uses",
                found,
                "Only a package with the name of a provider uses its folder in Connections. Shared code asks an interface"
                        + " that every provider answers");
    }

    @Test
    void shouldGiveEachProviderOneFolder() {
        assertThat(classes.stream()
                        .map(ConnectionFoldersArchTest::providerFolder)
                        .filter(name -> !name.isEmpty())
                        .distinct())
                .containsExactlyInAnyOrderElementsOf(Arrays.stream(IntegrationKind.values())
                        .map(kind -> kind.name().toLowerCase(Locale.ROOT))
                        .toList());
    }

    @Test
    void shouldAddNoCycleBetweenTheFoldersOfTheCore() {
        var uses = new TreeMap<String, Set<String>>();
        for (JavaClass type : connections()) {
            if (!providerFolder(type).isEmpty()) continue;
            for (JavaClass used : used(type)) {
                if (providerFolder(used).isEmpty() && !folder(used).equals(folder(type))) {
                    uses.computeIfAbsent(folder(type), folder -> new TreeSet<>())
                            .add(folder(used));
                }
            }
        }
        assertThat(uses).as("the folders that use another one").containsKey("connection");
        var found = new TreeSet<String>();
        uses.forEach((folder, targets) -> targets.stream()
                .filter(target -> reaches(uses, target, folder))
                .forEach(target -> found.add(folder + " -> " + target)));
        LegacyBoundaryBaseline.assertMatches(
                "connection-folder-cycles",
                found,
                "Two folders of Connections use each other. Pass a value, or let the lower folder publish an interface");
    }

    /** The exact package: {@code provider.slack.connection} is not {@code connection}. */
    @Test
    void shouldWriteAConnectionOnlyInItsOwnFolder() {
        var writers = classes.get(Connection.class).getMethods().stream()
                .filter(method ->
                        method.getFieldAccesses().stream().anyMatch(access -> access.getAccessType() != AccessType.GET))
                .collect(Collectors.toSet());
        assertThat(writers).as("the methods that change a connection").isNotEmpty();
        var found = new TreeSet<String>();
        for (JavaClass type : classes) {
            if (type.getPackageName().equals(CONNECTIONS + ".connection")) continue;
            if (used(type).stream().anyMatch(used -> used.isEquivalentTo(ConnectionRepository.class))) {
                found.add(type.getName() + " uses the repository");
            }
            type.getMethodCallsFromSelf().stream()
                    .filter(call -> writes(call, writers))
                    .forEach(call -> found.add(type.getName() + " calls " + call.getName()));
        }
        LegacyBoundaryBaseline.assertMatches(
                "connection-writers",
                found,
                "Only connections.connection reads the rows and changes a connection. Ask a service of that folder");
    }

    /** "Workspace" alone is a workspace of Hephaestus. A provider's name before it means the provider's own. */
    @Test
    void shouldNotPutTheNameOfAProviderBeforeWorkspace() {
        assertThat(classes.stream()
                        .filter(type -> !type.getPackageName().contains(".graphql."))
                        .map(JavaClass::getName)
                        .filter(name -> PROVIDER_BEFORE_WORKSPACE.matcher(name).find()))
                .as("name what the class does for the provider, not the workspace")
                .isEmpty();
    }

    private static boolean writes(JavaAccess<?> call, Set<JavaMethod> writers) {
        return call.getTarget().resolveMember().filter(writers::contains).isPresent();
    }

    private static boolean reaches(Map<String, Set<String>> uses, String from, String to) {
        var seen = new HashSet<String>();
        var open = new ArrayDeque<>(List.of(from));
        while (!open.isEmpty()) {
            String folder = open.pop();
            if (folder.equals(to)) return true;
            if (seen.add(folder)) open.addAll(uses.getOrDefault(folder, Set.of()));
        }
        return false;
    }

    private static List<JavaClass> connections() {
        return classes.stream().filter(ConnectionFoldersArchTest::inConnections).toList();
    }

    private static boolean inConnections(JavaClass type) {
        return (type.getPackageName() + ".").startsWith(CONNECTIONS + ".");
    }

    private static Set<JavaClass> used(JavaClass type) {
        return type.getDirectDependenciesFromSelf().stream()
                .map(dependency -> dependency.getTargetClass().getBaseComponentType())
                .filter(ConnectionFoldersArchTest::inConnections)
                .collect(Collectors.toSet());
    }

    /**
     * The first package below Connections. A folder of {@code connection} or of a provider counts as its own, so that
     * nesting hides no dependency.
     */
    private static String folder(JavaClass type) {
        String name = type.getPackageName();
        if (name.equals(CONNECTIONS)) return BASE;
        String provider = providerFolder(type);
        if (!provider.isEmpty()) return "provider." + provider;
        String path = name.substring(CONNECTIONS.length() + 1);
        return path.startsWith("connection.")
                ? "connection." + firstOf(path.substring("connection.".length()))
                : firstOf(path);
    }

    private static String providerFolder(JavaClass type) {
        String name = type.getPackageName();
        return name.startsWith(PROVIDER + ".") ? firstOf(name.substring(PROVIDER.length() + 1)) : "";
    }

    private static String firstOf(String path) {
        int end = path.indexOf('.');
        return end < 0 ? path : path.substring(0, end);
    }
}
