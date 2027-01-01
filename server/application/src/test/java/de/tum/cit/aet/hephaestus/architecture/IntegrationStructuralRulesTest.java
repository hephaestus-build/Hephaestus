package de.tum.cit.aet.hephaestus.architecture;

import static com.tngtech.archunit.base.DescribedPredicate.not;
import static com.tngtech.archunit.core.domain.JavaCall.Predicates.target;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.assignableTo;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.belongToAnyOf;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAPackage;
import static com.tngtech.archunit.core.domain.properties.HasName.Predicates.name;
import static com.tngtech.archunit.core.domain.properties.HasOwner.Predicates.With.owner;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.BASE_PACKAGE;
import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaAccess;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaCodeUnit;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.lang.ArchRule;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLookup;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionProvisioning;
import de.tum.cit.aet.hephaestus.context.connections.connection.WorkspaceCreationService;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionStrategy;
import de.tum.cit.aet.hephaestus.context.connections.integrations.TokenCheck;
import de.tum.cit.aet.hephaestus.context.sync.SyncJobService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.AccountWorkspaces;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.NewWorkspaces;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/** Structural fitness functions pinning the integration package layout and vendor-neutral core. */
class IntegrationStructuralRulesTest extends HephaestusArchitectureTest {

    @Test
    void shouldKeepCredentialsOutOfToolQueries() throws IOException {
        assertThat(TableUses.toolCredentialUses(classes)).isEmpty();
    }

    @Test
    void shouldAllowAProviderToReadItsOwnGrant() {
        assertThat(TableUses.protectedTablesIn(
                        "SELECT credentials_encrypted FROM figma.member_grant WHERE workspace_id=?"))
                .isEmpty();
    }

    @Test
    void shouldRefuseEvenNonsecretColumnsOfTheConnectionTable() {
        for (String sql : Set.of(
                "SELECT id FROM connection",
                "SELECT f.id FROM figma.file f JOIN public.connection c ON c.id=f.connection_id",
                "UPDATE connection SET state=? WHERE id=?",
                "SELECT id FROM figma.file WHERE connection_id IN (SELECT id FROM public.\"connection\")")) {
            assertThat(TableUses.protectedTablesIn(SourceSql.normalized(sql)))
                    .as(sql)
                    .containsExactly("connection");
        }
    }

    @Test
    void shouldKeepEachProviderIndependentOfItsSiblings() {
        for (String tool : ProviderAdapters.TOOLS) {
            noClasses()
                    .that()
                    .resideInAPackage(BASE_PACKAGE + ".." + tool + "..")
                    .should()
                    .dependOnClassesThat()
                    .resideInAnyPackage(ProviderAdapters.TOOLS.stream()
                            .filter(other -> !other.equals(tool))
                            .map(other -> BASE_PACKAGE + ".." + other + "..")
                            .toArray(String[]::new))
                    .because("An adapter uses the owner's port to reach another adapter.")
                    .check(classes);
        }
    }

    @Test
    void shouldOpenAnAdapterOnlyToItsOwnTool() {
        var found = new TreeSet<String>();
        for (JavaClass type : classes) {
            for (var dependency : type.getDirectDependenciesFromSelf()) {
                String tool = toolOf(dependency.getTargetClass());
                if (tool.isEmpty() || tool.equals(toolOf(type))) continue;
                String name = type.getName().substring(BASE_PACKAGE.length() + 1);
                found.add(name.replaceFirst("\\$.*", "") + " -> " + tool);
            }
        }
        assertThat(found)
                .as("Only the code of the same tool uses <module>.integrations.<tool>. Ask a port of the module, or let"
                        + " the tool declare it, and remove the line of a use you removed")
                .containsExactlyInAnyOrder(
                        "context.entities.items.scm.sync.backfill.HistoricalBackfillScheduler -> github",
                        "context.entities.items.scm.sync.backfill.HistoricalBackfillScheduler -> gitlab",
                        "context.entities.items.scm.workspace.ManualRepositoryMonitorService -> gitlab",
                        "context.entities.items.scm.workspace.WorkspaceRepositoryMonitorService -> github",
                        "context.entities.items.scm.workspace.WorkspaceRepositoryMonitorService -> gitlab",
                        "context.entities.items.scm.workspace.adapter.RepositoryRemovalRecoveryAdapter -> gitlab",
                        "context.evidence.submission.capture.FigJamWorkReader -> figma",
                        "context.evidence.submission.capture.FigmaSelectionReads -> figma");
    }

    /**
     * The tool whose folder {@code integrations.<tool>} holds the class, or an empty string. The folder is below a
     * module, or below a folder of Context such as {@code context.work}.
     */
    private static String toolOf(JavaClass type) {
        String name = type.getPackageName();
        if (!name.startsWith(BASE_PACKAGE + ".")) return "";
        String[] folders = name.substring(BASE_PACKAGE.length() + 1).split("\\.", -1);
        for (int at = 1; at < Math.min(folders.length - 1, 3); at++)
            if (folders[at].equals("integrations") && ProviderAdapters.TOOLS.contains(folders[at + 1]))
                return folders[at + 1];
        return "";
    }

    @Test
    void scmDomainDoesNotDependOnVendorAdapters() {
        ArchRule rule = noClasses()
                .that()
                .resideInAPackage("..scm.domain..")
                .should()
                .dependOnClassesThat()
                .resideInAnyPackage(ArchitectureTestConstants.PROVIDER_ADAPTERS)
                .because("SCM shared kernel must remain vendor-neutral.");
        rule.check(classes);
    }

    /**
     * Every way to add an account by its token asks the check of its tool in this one place. A second way could connect a
     * token that nobody checked.
     */
    @Test
    void shouldAddAnAccountByItsTokenInOnePlace() {
        ArchRule rule = noClasses()
                .that()
                .doNotHaveFullyQualifiedName(
                        ConnectionProvisioning.class.getPackageName() + ".WorkspaceTokens$ConfirmedToken")
                .should()
                .callMethodWhere(target(owner(assignableTo(ConnectionProvisioning.class)))
                        .and(target(name("addSource"))))
                .because("the token is confirmed before the connection becomes active.");
        rule.check(classes);
    }

    @Test
    void workDoesNotCreateWorkspaces() {
        assertThat(classes.stream()
                        .filter(type -> type.getPackageName().equals(BASE_PACKAGE + ".context")
                                || type.getPackageName().startsWith(BASE_PACKAGE + ".context."))
                        .flatMap(type -> type.getAccessesFromSelf().stream())
                        .filter(IntegrationStructuralRulesTest::createsWorkspace)
                        .map(JavaAccess::getDescription))
                .as("Connections starts the workspace. Work supplies its repositories.")
                .isEmpty();
    }

    private static boolean createsWorkspace(JavaAccess<?> access) {
        JavaClass target = access.getTargetOwner();
        String name = access.getName();
        if (target.isEquivalentTo(Workspace.class)) return name.equals("<init>") || name.equals("create");
        return name.startsWith("create")
                && (target.isAssignableTo(NewWorkspaces.class)
                        || target.isAssignableTo(WorkspaceCreationService.class)
                        || target.isAssignableTo(AccountWorkspaces.class)
                        || target.isAssignableTo(WorkspaceService.class));
    }

    /** Connect, replacement and a new workspace differ in what they ask, never in who answers. */
    @Test
    void shouldAskTheCheckOfATokenInOnePlace() {
        ArchRule rule = noClasses()
                .that()
                .doNotHaveFullyQualifiedName(ConnectionProvisioning.class.getPackageName() + ".TokenChecks")
                .should()
                .callMethodWhere(target(owner(assignableTo(TokenCheck.class))).and(target(name("check"))))
                .because("each way to store a token then gets the same answer about it.");
        rule.check(classes);
        var acceptsTokens = classes.stream()
                .filter(type -> type.isAssignableTo(ConnectionStrategy.class))
                .filter(type -> type.getDirectDependenciesFromSelf().stream()
                        .anyMatch(dependency -> dependency.getTargetClass().isEquivalentTo(TokenCheck.Question.class)))
                .map(ConnectionFoldersArchTest::providerFolder)
                .toList();
        assertThat(ToolImplementationsTest.shipped(TokenCheck.class).stream()
                        .map(check -> check.kind().path()))
                .as("one check for each tool that connects with a token")
                .containsExactlyInAnyOrderElementsOf(acceptsTokens);
    }

    /**
     * Without the attempt an event writes a step again after a retry, and it does not fail for the inbox. So what starts
     * with an attempt passes it on to each step.
     */
    @Test
    void shouldPassTheAttemptOnToEachStepOfAnEvent() {
        var open = new ArrayDeque<JavaCodeUnit>();
        for (JavaCodeUnit method : classes.get(EventSteps.class).getMethod("untracked").getAccessesToSelf().stream()
                .map(JavaAccess::getOrigin)
                .toList()) {
            open.add(method);
        }
        assertThat(open).as("the work that no event starts").isNotEmpty();
        var withoutAttempt = new HashSet<JavaCodeUnit>();
        while (!open.isEmpty()) {
            JavaCodeUnit method = open.remove();
            if (!inProduction(method.getOwner()) || runsASyncJob(method) || !withoutAttempt.add(method)) continue;
            Stream.concat(Stream.of(method), overriddenBy(method))
                    .flatMap(called -> called.getAccessesToSelf().stream())
                    .forEach(access -> open.add(access.getOrigin()));
        }
        assertThat(withoutAttempt.stream()
                        .filter(method -> method.getRawParameterTypes().stream()
                                .anyMatch(type -> type.isEquivalentTo(EventSteps.class)))
                        .map(JavaCodeUnit::getFullName))
                .as("methods that get an attempt and reach a call with EventSteps.untracked(). Pass the attempt on")
                .isEmpty();
    }

    /** A sync job reads the provider itself and stores a result of its own. So its work is no step of an event. */
    private static boolean runsASyncJob(JavaCodeUnit method) {
        return method.getMethodCallsFromSelf().stream()
                .anyMatch(call -> call.getTargetOwner().isEquivalentTo(SyncJobService.class)
                        && call.getName().equals("run"));
    }

    /** The methods of our interfaces and base classes through which a caller can reach this method. */
    private static Stream<JavaMethod> overriddenBy(JavaCodeUnit method) {
        JavaClass owner = method.getOwner();
        return Stream.concat(owner.getAllRawSuperclasses().stream(), owner.getAllRawInterfaces().stream())
                .filter(IntegrationStructuralRulesTest::inProduction)
                .flatMap(type -> type.getMethods().stream())
                .filter(inherited -> inherited.getName().equals(method.getName())
                        && inherited.getRawParameterTypes().size()
                                == method.getRawParameterTypes().size());
    }

    /** The inbox asks {@code ConnectionLookup} for whom an event is. It reads no connection itself. */
    @Test
    void shouldAskForTheConnectionsOfAnEventAndReadNone() {
        ArchRule rule = noClasses()
                .that()
                .resideInAnyPackage("..context.sync.inbox..", "..context.sync.webhook..")
                .should()
                .dependOnClassesThat(resideInAPackage("..context.connections.connection..")
                        .and(not(belongToAnyOf(
                                ConnectionLookup.class,
                                // A handler says with it that its connection ended.
                                ConnectionEndedException.class))))
                .because("the lock, the state and the settings of a connection are read in one place.");
        rule.check(classes);
    }

    /**
     * The webhook receiver checks who sent a delivery and hands it over. What another owner decides about it, such as the
     * consent of a channel, that owner decides in the transaction that stores it.
     */
    @Test
    void shouldAskNoOtherOwnerBeforeADeliveryIsStored() {
        ArchRule rule = noClasses()
                .that()
                .resideInAPackage("..context.sync.webhook..")
                .should()
                .dependOnClassesThat(new DescribedPredicate<>("another owner implements") {
                    @Override
                    public boolean test(JavaClass type) {
                        return type.getPackageName().startsWith(BASE_PACKAGE + ".context.connections.")
                                && type.getAllSubclasses().stream()
                                        .filter(HephaestusArchitectureTest::inProduction)
                                        .anyMatch(subclass ->
                                                !subclass.getPackageName().startsWith(BASE_PACKAGE + ".context.connections."));
                    }
                });
        rule.check(classes);
    }

    /** The eleven owners and the platform are the whole top level. */
    @Test
    void shouldHoldOnlyTheOwnersAndThePlatformAtTheTopLevel() {
        var owners = Set.of(
                "accounts",
                "ai",
                "context",
                "evaluation",
                "learning",
                "mentoring",
                "notifications",
                "operations",
                "organizations",
                "profile",
                "reviews");
        var actual = classes.stream()
                .map(JavaClass::getPackageName)
                .filter(name -> name.startsWith(BASE_PACKAGE + "."))
                .map(name -> name.substring(BASE_PACKAGE.length() + 1).replaceFirst("\\..*", ""))
                .collect(Collectors.toCollection(TreeSet::new));
        var expected = new TreeSet<>(owners);
        expected.add("platform");
        assertThat(actual).isEqualTo(expected);
    }

    /** A new class belongs to one of the owners or to the platform. The root package only wires them. */
    @Test
    void shouldHoldOnlyTheApplicationAndItsWiringInTheRootPackage() {
        var root = classes.stream()
                .filter(type -> type.getPackageName().equals(BASE_PACKAGE))
                .map(type -> type.getName().substring(BASE_PACKAGE.length() + 1).replaceFirst("\\$.*", ""))
                .filter(name -> !name.equals("package-info"))
                .collect(Collectors.toCollection(TreeSet::new));
        assertThat(root)
                .containsExactly(
                        "Application",
                        "OpenAPIConfiguration",
                        "OpenApiResponseSchemas",
                        "SecurityConfig",
                        "WebAppConfig",
                        "WebAppConfiguration",
                        "WebAppDiscoveryController",
                        "WebAppIndex",
                        "WebAppProperties",
                        "WebConfig");
    }
}
