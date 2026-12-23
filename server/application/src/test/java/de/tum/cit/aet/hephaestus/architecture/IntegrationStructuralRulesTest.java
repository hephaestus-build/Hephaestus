package de.tum.cit.aet.hephaestus.architecture;

import static com.tngtech.archunit.base.DescribedPredicate.not;
import static com.tngtech.archunit.core.domain.JavaCall.Predicates.target;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.assignableTo;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.belongToAnyOf;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAPackage;
import static com.tngtech.archunit.core.domain.properties.HasName.Predicates.name;
import static com.tngtech.archunit.core.domain.properties.HasOwner.Predicates.With.owner;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.fields;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.methods;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.BASE_PACKAGE;
import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.GENERATED_GRAPHQL_PACKAGE;
import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.PROVIDER_PORTS;
import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaAccess;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaCodeUnit;
import com.tngtech.archunit.core.domain.JavaField;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLookup;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProvisioning;
import de.tum.cit.aet.hephaestus.connections.inbox.EventAttempt;
import de.tum.cit.aet.hephaestus.connections.provider.TokenCheck;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobService;
import de.tum.cit.aet.hephaestus.workspaces.spi.FirstSource;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

/** Structural fitness functions pinning the integration package layout and vendor-neutral core. */
class IntegrationStructuralRulesTest extends HephaestusArchitectureTest {

    /** Migrations that a released changelog names. Their names can never change, and no other class may join them. */
    private static final Set<String> FROZEN_MIGRATIONS = Set.of(
            "de.tum.cit.aet.hephaestus.core.database.CommitContributorAuthorRelinkChange",
            "de.tum.cit.aet.hephaestus.core.database.CommitContributorProviderRepairChange",
            "de.tum.cit.aet.hephaestus.core.database.CommitIdentityResolutionSeedChange",
            "de.tum.cit.aet.hephaestus.core.database.GitLabCommitIdentityResolutionSeedChange",
            "de.tum.cit.aet.hephaestus.core.database.SystemSecretSealingChange",
            "de.tum.cit.aet.hephaestus.core.privacy.RestrictionAliasBackfillChange",
            "de.tum.cit.aet.hephaestus.core.privacy.ScmConnectionServerUrlBackfillChange",
            "de.tum.cit.aet.hephaestus.integration.core.connection.OutlineOriginBackfillChange");

    private static final Set<String> VENDOR_LITERALS = Set.of("GitHub", "GitLab", "Slack", "Outline");

    @Test
    void scmDomainDoesNotDependOnVendorAdapters() {
        ArchRule rule = noClasses()
                .that()
                .resideInAPackage("..scm.domain..")
                .should()
                .dependOnClassesThat()
                .resideInAnyPackage("..hephaestus..github..", "..hephaestus..gitlab..")
                .because("SCM shared kernel must remain vendor-neutral.");
        rule.check(classes);
    }

    /**
     * Every way to start a workspace asks the check of its tool in this one place. A second first source could connect a
     * token that nobody checked.
     */
    @Test
    void shouldStartAWorkspaceFromATokenInOnePlace() {
        List<JavaClass> firstSources = classes.stream()
                .filter(type -> type.isAssignableTo(FirstSource.class) && !type.isInterface())
                .toList();
        assertThat(firstSources)
                .extracting(JavaClass::getPackageName)
                .containsExactly(ConnectionProvisioning.class.getPackageName());

        ArchRule rule = noClasses()
                .that()
                .doNotBelongToAnyOf(
                        firstSources.stream().map(JavaClass::reflect).toArray(Class<?>[]::new))
                .should()
                .callMethodWhere(target(owner(assignableTo(ConnectionProvisioning.class)))
                        .and(target(name("withToken"))))
                .because("the token is confirmed before the connection becomes active.");
        rule.check(classes);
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
        assertThat(classes.stream().filter(type -> type.isAssignableTo(TokenCheck.class) && !type.isInterface()))
                .as("one check for each tool that connects with a token")
                .extracting(JavaClass::getSimpleName)
                .containsExactlyInAnyOrder("GitHubTokenCheck", "GitLabTokenCheck", "OutlineTokenCheck");
    }

    @Test
    void spiHasNoVendorLiteralIdentifiers() {
        ArchRule rule = classes()
                .that()
                .resideInAnyPackage(PROVIDER_PORTS)
                .should(hasNoVendorLiteralIn("simple class name", JavaClass::getSimpleName))
                .because("Unified SPI must be vendor-neutral by name.");
        rule.check(classes);
    }

    @Test
    void coreConsumerHasNoVendorLiteralIdentifiers() {
        ArchRule classRule = classes()
                .that()
                .resideInAPackage("..connections.inbox..")
                .should(hasNoVendorLiteralIn("simple class name", JavaClass::getSimpleName))
                .because("Consumer wiring must be vendor-neutral.");
        ArchRule fieldRule = fields().that()
                .areDeclaredInClassesThat()
                .resideInAPackage("..connections.inbox..")
                .should(hasNoVendorLiteralIn("field name", JavaField::getName))
                .because("Vendor-literal field names re-pin the consumer to a specific provider.");
        ArchRule methodRule = methods()
                .that()
                .areDeclaredInClassesThat()
                .resideInAPackage("..connections.inbox..")
                .should(hasNoVendorLiteralIn("method name", JavaMethod::getName))
                .because("Vendor-literal method names re-pin the consumer to a specific provider.");
        classRule.check(classes);
        fieldRule.check(classes);
        methodRule.check(classes);
    }

    /**
     * Without the attempt an event writes a step again after a retry, and it does not fail for the inbox. So what starts
     * with an attempt passes it on to each step.
     */
    @Test
    void shouldPassTheAttemptOnToEachStepOfAnEvent() {
        var open = new ArrayDeque<JavaCodeUnit>();
        for (JavaCodeUnit method : classes.get(EventAttempt.class).getMethod("none").getAccessesToSelf().stream()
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
                                .anyMatch(type -> type.isEquivalentTo(EventAttempt.class)))
                        .map(JavaCodeUnit::getFullName))
                .as("methods that get an attempt and reach a call with EventAttempt.none(). Pass the attempt on")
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
                .resideInAnyPackage("..connections.inbox..", "..connections.webhook..")
                .should()
                .dependOnClassesThat(resideInAPackage("..connections.connection..")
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
                .resideInAPackage("..connections.webhook..")
                .should()
                .dependOnClassesThat(new DescribedPredicate<>("another owner implements") {
                    @Override
                    public boolean test(JavaClass type) {
                        return type.getPackageName().startsWith(BASE_PACKAGE + ".connections.")
                                && type.getAllSubclasses().stream()
                                        .filter(HephaestusArchitectureTest::inProduction)
                                        .anyMatch(subclass ->
                                                !subclass.getPackageName().startsWith(BASE_PACKAGE + ".connections."));
                    }
                });
        rule.check(classes);
    }

    @Test
    void classNamesSpellGitHubAndGitLabAsTheBrandsDo() {
        // The generated GitLab client keeps the schema's own spelling (GLGitlabSubscription).
        ArchRule rule = noClasses()
                .that()
                .resideOutsideOfPackage(GENERATED_GRAPHQL_PACKAGE)
                .should()
                .haveSimpleNameContaining("Github")
                .orShould()
                .haveSimpleNameContaining("Gitlab")
                .because("the brands are spelled GitHub and GitLab; a second spelling splits every search and "
                        + "rename in two.");
        rule.check(classes);
    }

    /** The twelve owners, the platform and the packages of the eight frozen migrations are the whole top level. */
    @Test
    void shouldHoldOnlyTheOwnersAndThePlatformAtTheTopLevel() {
        var owners = Set.of(
                "accounts",
                "agentruns",
                "aimodels",
                "calibration",
                "connections",
                "delivery",
                "mentor",
                "operations",
                "practices",
                "reviews",
                "work",
                "workspaces");
        var actual = classes.stream()
                .map(JavaClass::getPackageName)
                .filter(name -> name.startsWith(BASE_PACKAGE + "."))
                .map(name -> name.substring(BASE_PACKAGE.length() + 1).replaceFirst("\\..*", ""))
                .collect(Collectors.toCollection(TreeSet::new));
        var expected = new TreeSet<>(owners);
        expected.add("platform");
        // Only the frozen migrations, which the next rule names.
        expected.add("core");
        expected.add("integration");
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
                        "ProblemSecurityResponses",
                        "SecurityConfig",
                        "WebAppConfig",
                        "WebAppConfiguration",
                        "WebAppDiscoveryController",
                        "WebAppIndex",
                        "WebAppProperties",
                        "WebConfig");
    }

    /** A released changelog names these classes, so they keep their old names and a source folder of their own. */
    @Test
    void shouldKeepOnlyTheFrozenMigrationsOutsideTheOwners() {
        var outside = classes.stream()
                .map(type -> type.getName().replaceFirst("\\$.*", ""))
                .filter(name -> name.matches(BASE_PACKAGE.replace(".", "\\.") + "\\.(?:core|integration)\\..*"))
                .filter(name -> !name.endsWith(".package-info"))
                .collect(Collectors.toCollection(TreeSet::new));
        assertThat(outside).isEqualTo(new TreeSet<>(FROZEN_MIGRATIONS));
    }

    private static <T> ArchCondition<T> hasNoVendorLiteralIn(String what, Function<? super T, String> identifier) {
        return new ArchCondition<T>("have no vendor literal (GitHub/GitLab/Slack/Outline) in the " + what) {
            @Override
            public void check(T item, ConditionEvents events) {
                String name = identifier.apply(item);
                String literal = findVendorLiteral(name);
                if (literal != null) {
                    events.add(SimpleConditionEvent.violated(
                            item, what + " '" + name + "' contains vendor literal '" + literal + "'"));
                }
            }
        };
    }

    private static @Nullable String findVendorLiteral(String identifier) {
        String lowered = identifier.toLowerCase(Locale.ROOT);
        for (String literal : VENDOR_LITERALS) {
            if (lowered.contains(literal.toLowerCase(Locale.ROOT))) {
                return literal;
            }
        }
        return null;
    }
}
