package de.tum.cit.aet.hephaestus.architecture;

import static com.tngtech.archunit.base.DescribedPredicate.alwaysTrue;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAPackage;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;
import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.BASE_PACKAGE;
import static org.assertj.core.api.Assertions.assertThat;

import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.ImportTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.util.TreeScanner;
import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaAccess;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaConstructor;
import com.tngtech.archunit.core.domain.JavaFieldAccess.AccessType;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.core.domain.JavaModifier;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ProviderResourceRegistrations;
import de.tum.cit.aet.hephaestus.connections.integrations.ConnectionStrategy;
import de.tum.cit.aet.hephaestus.connections.integrations.CredentialBundle;
import de.tum.cit.aet.hephaestus.connections.integrations.TokenRenewal;
import de.tum.cit.aet.hephaestus.connections.integrations.WebhookSetup;
import de.tum.cit.aet.hephaestus.platform.logging.CredentialMaskingCustomizer;
import jakarta.persistence.Entity;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.classfile.ClassFile;
import java.lang.classfile.constantpool.Utf8Entry;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.data.repository.Repository;
import org.springframework.modulith.NamedInterface;

/**
 * What each folder of Connections is for: one folder for each component. Other modules use only the types with a
 * {@link NamedInterface} mark, and the types of {@code contract}, whose package has the mark. The mark {@code spi} says
 * that another module implements the type.
 * {@code integrations.<name>} is for the code of one provider, and {@code integrations.calls} for what the calls of all of them
 * share.
 */
class ConnectionFoldersArchTest extends HephaestusArchitectureTest {
    private static final String CONNECTIONS = BASE_PACKAGE + ".connections";
    private static final String PROVIDER = CONNECTIONS + ".integrations";
    private static final String CALLS = PROVIDER + ".calls";
    private static final String SPI = "spi";
    private static final String CONTRACT = "contract";

    private static final Set<String> FOLDERS = Set.of(
            "connection",
            "connection.audit",
            "connection.encryption",
            "connection.oauth",
            CONTRACT,
            "inbox",
            "integrations",
            "cleanup",
            "integrations.calls",
            "rules",
            "webhook");

    private static final Pattern SECRET_NAME =
            Pattern.compile("(?:token|secret|password|(?:api|private)Key)(?!Fingerprint)", Pattern.CASE_INSENSITIVE);

    private static final Pattern PROVIDER_BEFORE_WORKSPACE =
            Pattern.compile("(?i:" + ProviderAdapters.NAME.pattern() + ")Workspace");

    private static final Path SOURCES = Path.of("src/main/java");

    private static final Pattern TYPE_NAME =
            Pattern.compile(Pattern.quote(CONNECTIONS) + "(?:\\.[a-z]\\w*)*\\.[A-Z]\\w*");

    /** What the source of each class names. The compiler copies a constant, so the class file can hide its owner. */
    private static final Map<String, Set<String>> NAMED = namedInSources();

    @Test
    void connectionsCannotDependOnWorkOrItsProviderQueries() {
        noClasses()
                .that()
                .resideInAPackage(CONNECTIONS + "..")
                .should()
                .dependOnClassesThat()
                .resideInAPackage(BASE_PACKAGE + ".work..")
                .check(classes);
    }

    @Test
    void shouldGiveEachComponentOneFolder() {
        assertThat(connections().stream()
                        .filter(type -> !type.getSimpleName().equals("package-info"))
                        .filter(type -> providerFolder(type).isEmpty())
                        .map(ConnectionFoldersArchTest::folder)
                        .collect(Collectors.toSet()))
                .as(
                        "a type lies in the folder of the component that gives it its meaning, and none in the base package")
                .isEqualTo(FOLDERS);
    }

    @Test
    void shouldMarkExactlyTheTypesThatAnotherModuleImplements() {
        var found = new TreeSet<String>();
        for (JavaClass type : connections()) {
            if (!isPublished(type) || folder(type).equals(CONTRACT)) continue;
            Set<String> marks = marks(type);
            if (!Set.of(folder(type), SPI).containsAll(marks)) {
                found.add(type.getName() + " has the mark " + marks + " and is in " + folder(type));
            }
            boolean implemented =
                    type.getAllSubclasses().stream().anyMatch(implementation -> !inConnections(implementation));
            boolean marked = marks(type).contains(SPI) || marks(outermost(type)).contains(SPI);
            if (implemented && !marked) {
                found.add(type.getName() + " has an implementation outside Connections and no mark spi");
            } else if (!implemented && marked && type.getEnclosingClass().isEmpty()) {
                found.add(type.getName() + " has the mark spi and no implementation outside Connections");
            }
        }
        assertThat(found)
                .as("Another module implements each type with the mark spi, and no other type outside the contract")
                .isEmpty();
    }

    /** Leaves out {@code integrations.<name>}: the mark on that package publishes each public type in it. */
    @Test
    void shouldPublishATypeOnlyWhileAnotherModuleUsesIt() {
        var usedOutside = classes.stream()
                .filter(type -> !inConnections(type))
                .flatMap(type -> used(type).stream())
                .map(ConnectionFoldersArchTest::outermost)
                .collect(Collectors.toSet());
        assertThat(connections().stream()
                        .filter(ConnectionFoldersArchTest::isPublished)
                        .filter(type -> !usedOutside.contains(outermost(type)))
                        .map(JavaClass::getName))
                .as("the marked types that only Connections uses. Remove the mark")
                .isEmpty();
    }

    @Test
    void shouldShowOnlyPublishedTypesInAPublishedType() {
        var found = new TreeSet<String>();
        for (JavaClass type : connections()) {
            if (!isPublished(type)) continue;
            for (JavaClass used : used(type)) {
                boolean lower = List.of(folder(type), "integrations", CONTRACT).contains(folder(used));
                boolean credential = outermost(used).isEquivalentTo(CredentialBundle.class)
                        && !folder(type).equals("integrations");
                boolean hidden = !isPublished(used) && !outermost(used).equals(outermost(type));
                if (!lower || credential || hidden) {
                    found.add(type.getName() + " -> " + used.getName());
                }
            }
        }
        assertThat(found)
                .as(
                        "A published type of Connections uses published types of its own folder, of connections.integrations"
                                + " and of connections.contract. Outside connections.integrations it shows no credential")
                .isEmpty();
    }

    /** Another module asks through the client of a provider, which signs the request. */
    @Test
    void shouldOfferNoTokenToAnotherModule() {
        var found = new TreeSet<String>();
        for (JavaClass type : classes) {
            if (!inConnections(type)) {
                if (used(type).stream().anyMatch(used -> outermost(used).isEquivalentTo(CredentialBundle.class))) {
                    found.add(type.getName() + " uses a stored credential");
                }
            } else if ((isPublished(type) || isPublishedByAProvider(type))
                    && !outermost(type).isEquivalentTo(CredentialBundle.class)) {
                type.getMethods().stream()
                        .filter(method -> !method.getModifiers().contains(JavaModifier.PRIVATE))
                        .filter(method -> SECRET_NAME.matcher(method.getName()).find())
                        .filter(method -> method.getReturnType().getAllInvolvedRawTypes().stream()
                                .anyMatch(shown -> shown.isEquivalentTo(String.class)))
                        .forEach(method -> found.add(type.getName() + " offers " + method.getName()));
            }
        }
        assertThat(found)
                .as("only Connections holds what signs a request to a provider. Ask the client of the provider")
                .isEmpty();
    }

    @Test
    void shouldNameNoProviderInAPublishedTypeOfTheCore() {
        var found = new TreeSet<String>();
        for (JavaClass type : connections()) {
            // ProviderCouplingArchTest checks each contract against the tool of its folder, including literals.
            if (!isPublished(type) || folder(type).equals(CONTRACT)) continue;
            Stream.concat(
                            Stream.of(type.getSimpleName()),
                            type.getMembers().stream()
                                    .filter(member -> !member.getModifiers().contains(JavaModifier.PRIVATE))
                                    .filter(member -> !member.getModifiers().contains(JavaModifier.SYNTHETIC))
                                    .map(member -> member.getName()))
                    .filter(name -> ProviderAdapters.NAME.matcher(name).find())
                    .forEach(name -> found.add(type.getName() + " names " + name));
        }
        assertThat(found)
                .as(
                        "Only connections.integrations.<name> names a provider. Ask its adapter, or let the adapter declare it")
                .isEmpty();
    }

    @Test
    void shouldLetNoProviderUseAnother() {
        slices().matching(PROVIDER + ".(*)..")
                .should()
                .notDependOnEachOther()
                .ignoreDependency(alwaysTrue(), resideInAPackage(CALLS + ".."))
                .because("a provider uses its own folder and connections.integrations.calls, which uses no provider")
                .check(classes);
    }

    @Test
    void shouldOpenTheFolderOfAProviderOnlyToTheCodeOfThatProvider() {
        var found = new TreeSet<String>();
        for (JavaClass type : classes) {
            for (JavaClass used : used(type)) {
                String name = providerFolder(used);
                if (!name.isEmpty() && !(type.getPackageName() + ".").contains("." + name + ".")) {
                    found.add(type.getName() + " -> " + used.getName());
                }
            }
        }
        assertThat(found)
                .as("Only a package with the name of a provider uses its folder in Connections. Shared code asks an"
                        + " interface that every provider answers")
                .isEmpty();
    }

    @Test
    void shouldKeepProviderContractsSeparate() {
        String contract = CONNECTIONS + "." + CONTRACT;
        var found = new TreeSet<String>();
        for (JavaClass type : classes) {
            String caller = type.getPackageName();
            String provider = Stream.of(caller.split("\\."))
                    .filter(ProviderAdapters.TOOLS::contains)
                    .findFirst()
                    .orElse("");
            if (provider.isEmpty() && !caller.equals(contract)) continue;
            for (JavaClass used : used(type)) {
                String target = used.getPackageName();
                if (!target.startsWith(contract + ".")) continue;
                if (!firstOf(target.substring(contract.length() + 1)).equals(provider)) {
                    found.add(type.getName() + " -> " + used.getName());
                }
            }
        }
        assertThat(found)
                .as(
                        "Only the matching provider may use a provider contract from an adapter or from connections.contract")
                .isEmpty();
    }

    @Test
    void shouldGiveEachProviderOneFolder() {
        assertThat(classes.stream()
                        .map(ConnectionFoldersArchTest::providerFolder)
                        .filter(name -> !name.isEmpty())
                        .distinct())
                .containsExactlyInAnyOrderElementsOf(ToolImplementationsTest.shipped(ConnectionStrategy.class).stream()
                        .map(strategy -> strategy.kind().path())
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
        assertThat(found)
                .as("Two folders of Connections use each other. Pass a value, or let the lower folder publish"
                        + " an interface")
                .isEmpty();
    }

    /**
     * A removal outlives its connection and can belong to two, so it gets the resource and the IDs. A credential, a
     * setting or a stored webhook that it read itself would be a second reader of what Connection may change.
     */
    @Test
    void shouldLetTheCleanupKnowNothingOfAConnection() {
        assertThat(connections().stream()
                        .filter(type -> folder(type).equals("cleanup"))
                        .toList())
                .isNotEmpty();
        noClasses()
                .that()
                .resideInAPackage(CONNECTIONS + ".cleanup..")
                .should()
                .dependOnClassesThat()
                .resideInAPackage(CONNECTIONS + ".connection..")
                .check(classes);
    }

    /** The other owners get a view. A row that they could load, they could also change without the rules of a removal. */
    @Test
    void shouldKeepTheRowsOfTheCleanupInItsOwnFolder() {
        var rows = resideInAPackage(CONNECTIONS + ".cleanup..")
                .and(DescribedPredicate.describe(
                        "are an entity or a repository",
                        (JavaClass type) ->
                                type.isAnnotatedWith(Entity.class) || type.isAssignableTo(Repository.class)));
        assertThat(connections().stream().filter(rows).toList()).isNotEmpty();
        noClasses()
                .that()
                .resideOutsideOfPackage(CONNECTIONS + ".cleanup..")
                .should()
                .dependOnClassesThat(rows)
                .check(classes);
    }

    /**
     * A provider compares and creates its webhooks. Connection decides when, records each creation before it is sent, and
     * stores the result. A provider that did this itself would need its own answer to a refusal and to a lost reply.
     */
    @Test
    void shouldLetOnlyConnectionStoreAndScheduleWebhooks() {
        assertThat(classes.get(WebhookSetup.class).getAllSubclasses()).isNotEmpty();
        noClasses()
                .that()
                .resideInAPackage(PROVIDER + "..")
                .should()
                .dependOnClassesThat()
                .areAssignableTo(ProviderResourceRegistrations.class)
                .check(classes);
        noClasses()
                .that()
                .resideOutsideOfPackages(CONNECTIONS + ".connection", PROVIDER + "..")
                .should()
                .dependOnClassesThat()
                .areAssignableTo(WebhookSetup.class)
                .check(classes);
    }

    /** A provider looks at a token and renews it. Connection decides when, and stores the result. */
    @Test
    void shouldLetOnlyConnectionRenewAndStoreTokens() {
        assertThat(classes.get(TokenRenewal.class).getAllSubclasses()).isNotEmpty();
        var renewals = DescribedPredicate.describe(
                "implement TokenRenewal", (JavaClass type) -> type.isAssignableTo(TokenRenewal.class));
        noClasses()
                .that(renewals)
                .should()
                .dependOnClassesThat()
                .resideInAPackage(CONNECTIONS + ".connection")
                .check(classes);
        noClasses()
                .that()
                .resideOutsideOfPackages(CONNECTIONS + ".connection", PROVIDER + "..")
                .should()
                .dependOnClassesThat()
                .areAssignableTo(TokenRenewal.class)
                .check(classes);
    }

    /** The exact package: {@code integrations.slack.connection} is not {@code connection}. */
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
        assertThat(found)
                .as("Only connections.connection reads the rows and changes a connection. Ask a service of that folder")
                .isEmpty();
    }

    /** A repository over the entity counts as a use of it. */
    @Test
    void shouldLetNoProviderUseTheStoredConnection() {
        var adapters = connections().stream()
                .filter(type -> !providerFolder(type).isEmpty())
                .toList();
        assertThat(adapters).as("the classes of the providers").isNotEmpty();
        assertThat(adapters.stream()
                        .filter(type -> used(type).stream().anyMatch(used -> used.isEquivalentTo(Connection.class)))
                        .map(JavaClass::getName))
                .as("An adapter asks its provider and reports the answer. Only connections.connection reads and changes"
                        + " the stored connection. Ask a service of that folder")
                .isEmpty();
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

    @Test
    void shouldSeeTheOwnerOfAConstantInEachForm() throws IOException {
        var source = JavaSources.parse("""
                import static de.tum.cit.aet.hephaestus.connections.connection.Names.FIRST;
                import de.tum.cit.aet.hephaestus.connections.inbox.Event.Header;
                import de.tum.cit.aet.hephaestus.connections.inbox.OnlyInAComment;
                /** See {@link OnlyInAComment}. */
                class Sample {
                    String first = FIRST;
                    String header = Header.NAME;
                    String full = de.tum.cit.aet.hephaestus.connections.webhook.Limits.LONGEST;
                    String other = de.tum.cit.aet.hephaestus.work.Limits.LONGEST;
                }
                """);
        assertThat(named(source))
                .containsExactlyInAnyOrder(
                        CONNECTIONS + ".connection.Names",
                        CONNECTIONS + ".inbox.Event",
                        CONNECTIONS + ".webhook.Limits");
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

    static boolean inConnections(JavaClass type) {
        return (type.getPackageName() + ".").startsWith(CONNECTIONS + ".");
    }

    /** A type of the core that other modules may use: what carries a mark, or lies in the contract. */
    private static boolean isPublished(JavaClass type) {
        return !type.getSimpleName().equals("package-info")
                && providerFolder(type).isEmpty()
                && !marks(type).isEmpty();
    }

    /** What {@code integrations.<name>} itself holds is for the code of that provider in other modules. */
    private static boolean isPublishedByAProvider(JavaClass type) {
        String name = providerFolder(type);
        return !name.isEmpty()
                && type.getPackageName().equals(PROVIDER + "." + name)
                && type.getModifiers().contains(JavaModifier.PUBLIC);
    }

    private static Set<String> marks(JavaClass type) {
        if (folder(type).equals(CONTRACT)) return Set.of(CONTRACT);
        return type.tryGetAnnotationOfType(NamedInterface.class)
                .map(mark -> Set.of(mark.name()))
                .orElse(Set.of());
    }

    static JavaClass outermost(JavaClass type) {
        return type.getEnclosingClass()
                .map(ConnectionFoldersArchTest::outermost)
                .orElse(type);
    }

    /**
     * From the class file and from the source, which alone shows whose constant the class holds a copy of. A generated
     * client is a library, so only the class file shows a use of it.
     */
    static Set<JavaClass> used(JavaClass type) {
        return Stream.concat(
                        type.getDirectDependenciesFromSelf().stream()
                                .map(dependency -> dependency.getTargetClass().getBaseComponentType()),
                        NAMED.getOrDefault(type.getName(), Set.of()).stream()
                                .filter(classes::contain)
                                .map(classes::get))
                .filter(ConnectionFoldersArchTest::inConnections)
                .collect(Collectors.toSet());
    }

    private static Map<String, Set<String>> namedInSources() {
        try (var files = Files.walk(SOURCES)) {
            var naming = files.filter(file -> file.toString().endsWith(".java"))
                    .filter(ConnectionFoldersArchTest::namesConnections)
                    .toList();
            return JavaSources.parse(naming).stream()
                    .collect(Collectors.toMap(ConnectionFoldersArchTest::className, ConnectionFoldersArchTest::named));
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    private static boolean namesConnections(Path file) {
        try {
            return Files.readString(file).contains(CONNECTIONS + ".");
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    private static String className(CompilationUnitTree source) {
        String file = Path.of(source.getSourceFile().toUri()).getFileName().toString();
        return source.getPackageName() + "." + file.substring(0, file.length() - ".java".length());
    }

    /** The outermost types of Connections that the code of a source names. A link in a comment is no use. */
    private static Set<String> named(CompilationUnitTree source) {
        var names = new TreeSet<String>();
        new TreeScanner<Void, Void>() {
            @Override
            public Void visitImport(ImportTree line, Void unused) {
                return null;
            }

            @Override
            public Void visitIdentifier(IdentifierTree name, Void unused) {
                names.add(name.getName().toString());
                return null;
            }

            @Override
            public Void visitMemberSelect(MemberSelectTree name, Void unused) {
                names.add(name.toString());
                return super.visitMemberSelect(name, null);
            }
        }.scan(source, null);
        var imported = source.getImports().stream()
                .map(line -> line.getQualifiedIdentifier().toString())
                .filter(name -> names.contains(name.substring(name.lastIndexOf('.') + 1)));
        return Stream.concat(imported, names.stream())
                .map(TYPE_NAME::matcher)
                .filter(Matcher::lookingAt)
                .map(Matcher::group)
                .collect(Collectors.toSet());
    }

    /**
     * The first package below Connections. A folder of {@code connection} or {@code integrations} counts as its own, so that
     * nesting hides no dependency.
     */
    static String folder(JavaClass type) {
        String name = type.getPackageName();
        if (name.equals(CONNECTIONS)) return "";
        String provider = providerFolder(type);
        if (!provider.isEmpty()) return "integrations." + provider;
        if ((name + ".").startsWith(CALLS + ".")) return "integrations.calls";
        String path = name.substring(CONNECTIONS.length() + 1);
        return path.startsWith("connection.")
                ? "connection." + firstOf(path.substring("connection.".length()))
                : firstOf(path);
    }

    /** The name of the provider that the type is for. Empty for a type of the core. */
    static String providerFolder(JavaClass type) {
        String name = type.getPackageName();
        if ((name + ".").startsWith(CALLS + ".")) return "";
        return name.startsWith(PROVIDER + ".") ? firstOf(name.substring(PROVIDER.length() + 1)) : "";
    }

    private static String firstOf(String path) {
        int end = path.indexOf('.');
        return end < 0 ? path : path.substring(0, end);
    }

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

    /** Only Connection compares a call with the connection that it began on. A client asks, and its caller gets the answer. */
    @Test
    void shouldLetOnlyConnectionSayThatTheConnectionEnded() {
        Set<String> saying = classes.stream()
                .filter(ConnectionFoldersArchTest::inConnections)
                .filter(type -> type.getAccessesFromSelf().stream()
                        .filter(access -> access.getTargetOwner().isEquivalentTo(ConnectionEndedException.class))
                        .anyMatch(access -> access.getName().equals(JavaConstructor.CONSTRUCTOR_NAME)))
                .map(type -> firstOf(folder(type)))
                .collect(Collectors.toSet());
        assertThat(saying)
                .as("the parts of Connections that throw ConnectionEndedException")
                .containsExactly("connection");
    }
}
