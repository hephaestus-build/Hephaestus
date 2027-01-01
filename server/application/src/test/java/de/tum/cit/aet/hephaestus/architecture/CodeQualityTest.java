package de.tum.cit.aet.hephaestus.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.fields;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.BASE_PACKAGE;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaField;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountAbsorptionContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.ai.contract.PersonalReviews;
import de.tum.cit.aet.hephaestus.ai.contract.ReportDrafts;
import de.tum.cit.aet.hephaestus.connections.connection.audit.ConnectionAuditAccountErasureAdapter;
import de.tum.cit.aet.hephaestus.operations.research.ResearchDisclosureAccountErasureAdapter;
import de.tum.cit.aet.hephaestus.platform.events.EventPublicationStore;
import de.tum.cit.aet.hephaestus.work.spi.SourcePeople;
import de.tum.cit.aet.hephaestus.work.spi.ToolPersonRows;
import de.tum.cit.aet.hephaestus.work.spi.ToolWorkPeople;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.repository.Repository;
import org.springframework.stereotype.Service;

/** Rules on how the code is written that the compiler and the linters do not check. */
class CodeQualityTest extends HephaestusArchitectureTest {

    @Nested
    class MethodComplexityTests {
        /* Boolean-parameter count is a proxy here since ArchUnit cannot measure cyclomatic complexity directly. */
        @Test
        void serviceMethodsAvoidExcessiveBooleanParams() {
            ArchCondition<JavaClass> avoidManyBooleans =
                    new ArchCondition<>("avoid methods with more than 2 boolean parameters") {
                        @Override
                        public void check(JavaClass javaClass, ConditionEvents events) {
                            javaClass.getMethods().stream()
                                    .filter(m -> m.getOwner().equals(javaClass))
                                    .filter(m -> !m.getName().startsWith("$"))
                                    .forEach(method -> {
                                        long booleanCount = method.getRawParameterTypes().stream()
                                                .filter(p -> p.getName().equals("boolean")
                                                        || p.getName().equals("java.lang.Boolean"))
                                                .count();
                                        if (booleanCount > 2) {
                                            events.add(SimpleConditionEvent.violated(
                                                    javaClass,
                                                    String.format(
                                                            "COMPLEXITY: %s.%s has %d boolean params - consider using"
                                                                    + " enum or builder",
                                                            javaClass.getSimpleName(),
                                                            method.getName(),
                                                            booleanCount)));
                                        }
                                    });
                        }
                    };

            ArchRule rule = classes()
                    .that()
                    .haveSimpleNameEndingWith("Service")
                    .should(avoidManyBooleans)
                    .because("Multiple boolean parameters indicate complexity and poor API design");

            rule.check(classes);
        }
    }

    @Nested
    @DisplayName("Security Patterns")
    class SecurityPatternTests {

        @Test
        void tokenServicesInSecurityPackages() {
            ArchCondition<JavaClass> beInTokenAppropriatePackage =
                    new ArchCondition<>("be in security, credentials, auth, app, common, or connections package") {
                        @Override
                        public void check(JavaClass javaClass, ConditionEvents events) {
                            String packageName = javaClass.getPackageName();
                            boolean isInAppropriatePackage = packageName.contains(".app")
                                    || packageName.contains(".auth")
                                    || packageName.contains(".security")
                                    || packageName.contains(".credentials")
                                    || packageName.contains(".common")
                                    || packageName.contains(".connections");

                            if (!isInAppropriatePackage) {
                                events.add(SimpleConditionEvent.violated(
                                        javaClass,
                                        String.format(
                                                "%s handles tokens but is not in"
                                                        + " app/auth/security/credentials/common/connections package",
                                                javaClass.getSimpleName())));
                            }
                        }
                    };

            ArchRule rule = classes()
                    .that()
                    .haveSimpleNameContaining("Token")
                    .and()
                    .haveSimpleNameEndingWith("Service")
                    .should(beInTokenAppropriatePackage)
                    .because("Token handling should be centralized in security-related packages");

            rule.check(classes);
        }
    }

    @Nested
    class DependencyInversionTests {

        /* ObjectProvider is a valid way to break cycles, but new usages must justify themselves below. */
        @Test
        void objectProviderUsageIsLimited() {
            Set<String> knownCycleBreakers = Set.of(
                    "FairRetryPostProcessor", // A static BeanPostProcessor must not initialize JDBC/serializer beans
                    // early.
                    "AccountPurger", // PersonDataService's registry includes CoreAccountPersonDataCatalog, which
                    // depends on this purger; resolve the erasure coordinator after initialization.
                    "ProviderMembershipService", // Sync callers exist on every role; PeopleRegistryService is
                    // server-only.
                    "MemberConnectionsService", // Every role reads the choices; PeopleRegistryService and MemberLocks
                    // are server-only.
                    "MembershipDecisions", // Reads exist on every role; the recent sign-in check is server-only.
                    "RequestRoutes", // Servlet filters are built before the handler mapping.
                    "ProviderSyncLocks", // A provider sync's callers exist on every role; PeopleRegistryService is
                    // server-only.
                    "OtherLinks", // Exists on every role; PeopleRegistryService is
                    // server-only.
                    "MembershipAudit", // MemberRemovalContributor is implemented by project, which is server-only; on
                    // another role no module keeps an admin's removal
                    "PracticeService", // Only a catalog practice with a workflow needs WorkflowVersionService, which
                    // exists on the server role.
                    "PracticeDeletionTags", // Only draft tags need PracticeTrials, which exists on the server role.
                    "ResultQueriesImpl", // Persistence slices load this repository fragment without the
                    // capture-role ResultFreshness bean, required only by source-filtered reads.
                    "ConnectionPurgeContributor", // Exists wherever workspaces are purged;
                    // ConnectionProviderResourceCleanup is server-only.
                    "CasePersonDataCatalog", // Exists on every role; UnattributedResults is server-only, and
                    // CalibrationCleanup also needs the address of the runtime.
                    "ExactPersonIdentityResolver",
                    "GitLabInitializationService", // Optional GitLab beans gated by @ConditionalOnProperty
                    "GitLabUserService", // Always present for the GitLab processors; its GraphQL client beans exist
                    // only
                    // when GitLab is enabled (@ConditionalOnProperty)
                    "SlackJoinAdapter", // Settles joins on the server even when the Slack client is disabled.
                    "SlackReplyRemoval", // Ends the removal of a reply on the server even when Slack is off and
                    // no client exists
                    "PracticesPersonDataCatalog", // SlackReplyDeletion exists only while Slack is enabled; without
                    // it the erasure freezes no reply, and the administrator resolves the replies.
                    "SlackReplyDeletionPersonDataStore", // The same optional Slack port, read when a preview freezes.
                    "PersonalSessionRuntime", // The client of the runtime exists only with its address; without it a call
                    // answers 503.
                    "DeclaredActions", // Exists on every role; the tools' ActionTargets are server-only.
                    "WorkComments", // The writers and addresses of a tool are server-only, and GitLab's exist only
                    // while GitLab is enabled.
                    "PersonalCallbacks", // Slack replies are optional on the server.
                    "SlackManifest", // The discussion is server-only, and it needs the registry that includes this
                    // manifest.
                    "SlackMessageContent", // Slack is optional on the server.
                    "SlackNoticeContent", // Account-link blocks and the agent runtime are optional on the server.
                    "FeedbackSendQueue", // Breaks the queue -> card command settlement -> queue cycle; a cancelled
                    // send ends without its adapter, so the queue settles the open command itself
                    "HistoricalBackfillScheduler", // Optional GitLab backfill service gated by @ConditionalOnProperty
                    "WorkspaceScopedTables", // EntityManagerFactory is consumed transitively by
                    // HibernatePropertiesCustomizer — lazy lookup breaks the EMF<->tenancy
                    // startup cycle (see WorkspaceScopedTables javadoc)
                    "SecurityConfig", // InstalledClientRegistry is server-role only; the CORS configuration
                    // it contributes origins to is built on every runtime role
                    "ConnectionErasures", // Breaks the circular reference with each module that erases its rows
                    // and also reads connections
                    "ProviderResourceOperations", // Adapters are server-role beans; migration mode does not dispatch
                    // provider operations.
                    "GitLabResourceAdapter", // The client is conditional on GitLab runtime; without it a removal waits
                    // for authorization.
                    "SlackResourceAdapter", // SlackOAuthClient is conditional on Slack being enabled; without it a
                    // removal waits for authorization.
                    "OutlineResourceAdapter", // The client is conditional on Outline runtime; without it a removal
                    // waits for authorization.
                    "PersonalDispatchGrant", // PersonalAttemptLeases is server-only; an absent port grants no personal
                    // call
                    "PersonalModelAdmissionAdapter", // RunModelCalls is optional; without it no personal model
                    // is set up, so readiness and the call agree
                    "ToolActionStore", // Whoever proposes actions may supply a gate and take receipts. A server without
                    // such an owner asks nobody
                    "OutlineCommentCalls" // The Outline clients are conditional on Outline; without them the actions
                    // are not offered
                    );

            ArchCondition<JavaField> beJustifiedProvider =
                    new ArchCondition<>("resolve an optional role dependency or a documented cycle") {
                        @Override
                        public void check(JavaField field, ConditionEvents events) {
                            String ownerName = field.getOwner().getSimpleName();
                            if (!knownCycleBreakers.contains(ownerName)) {
                                events.add(SimpleConditionEvent.violated(
                                        field,
                                        String.format(
                                                "ObjectProvider usage in %s has neither an optional role dependency"
                                                        + " nor a documented cycle",
                                                field.getFullName())));
                            }
                        }
                    };

            ArchRule rule = fields().that()
                    .haveRawType(ObjectProvider.class)
                    .should(beJustifiedProvider)
                    .because("ObjectProvider resolves optional role dependencies and documented dependency cycles");

            rule.check(classes);
        }
    }

    @Nested
    class DataAccessTests {

        /* A @Configuration class, or a class nested in one such as the post-processor it registers. */
        private static final DescribedPredicate<JavaClass> CONFIGURATION = DescribedPredicate.describe(
                "@Configuration classes and the classes nested in them",
                javaClass -> javaClass.isMetaAnnotatedWith(Configuration.class)
                        || javaClass
                                .getEnclosingClass()
                                .map(enclosing -> enclosing.isMetaAnnotatedWith(Configuration.class))
                                .orElse(false));

        /*
         * The person-data boundary includes Accounts privacy, its SPI adapters, source owners, account
         * absorption, the two account adapters that unlink audit and disclosure records and callers of the copy fence's leased
         * session. PersonalDataMapArchTest checks erasure coverage, including tables without an entity.
         */
        private static final DescribedPredicate<JavaClass> PERSON_DATA_BOUNDARY = DescribedPredicate.describe(
                "the person-data boundary",
                javaClass -> javaClass.getPackageName().startsWith(BASE_PACKAGE + ".accounts.privacy")
                        || javaClass.isAssignableTo(
                                JavaClass.Predicates.resideInAPackage(BASE_PACKAGE + ".accounts.privacy.spi.."))
                        || javaClass.isAssignableTo(SourcePeople.class)
                        || javaClass.isAssignableTo(ToolWorkPeople.class)
                        || javaClass.isAssignableTo(ToolPersonRows.class)
                        || javaClass.isAssignableTo(PersonalReviews.class)
                        || javaClass.isAssignableTo(ReportDrafts.class)
                        || javaClass.isEquivalentTo(ConnectionAuditAccountErasureAdapter.class)
                        || javaClass.isEquivalentTo(ResearchDisclosureAccountErasureAdapter.class)
                        || javaClass.isAssignableTo(AccountAbsorptionContributor.class)
                        || javaClass.getDirectDependenciesFromSelf().stream()
                                .anyMatch(dependency ->
                                        dependency.getTargetClass().isEquivalentTo(PersonDataCopyFence.Lease.class)));

        /*
         * Spring's JDBC templates and clients run SQL that neither the tenancy statement inspector nor the
         * repository query rules can see. Configuration hands them to libraries. platform.persistence
         * and the two named classes hold the schema infrastructure that has to run outside a
         * repository's transaction, and the person-data boundary has its own guard.
         */
        @Test
        void rawSqlLivesInRepositories() {
            noClasses()
                    .that()
                    .resideInAPackage(BASE_PACKAGE + "..")
                    .and()
                    .resideOutsideOfPackage(BASE_PACKAGE + ".platform.persistence..")
                    .and()
                    .doNotBelongToAnyOf(EventPublicationStore.class)
                    .and()
                    .areNotAssignableTo(Repository.class)
                    .and(DescribedPredicate.not(CONFIGURATION))
                    .and(DescribedPredicate.not(PERSON_DATA_BOUNDARY))
                    .should()
                    .dependOnClassesThat()
                    .resideInAPackage("org.springframework.jdbc.core..")
                    .because("SQL belongs in a Spring Data repository method (JPQL or native @Query), where the "
                            + "tenancy inspector and the repository rules apply to it")
                    .check(classes);
        }
    }

    @Nested
    class LiskovSubstitutionTests {

        @Test
        void serviceMethodsDoNotDeclareGenericException() {
            ArchCondition<JavaClass> notDeclareGenericException =
                    new ArchCondition<>("not declare generic Exception in methods") {
                        @Override
                        public void check(JavaClass javaClass, ConditionEvents events) {
                            javaClass.getMethods().stream()
                                    .filter(m -> m.getOwner().equals(javaClass))
                                    .filter(m -> !m.getName().startsWith("$"))
                                    .filter(m -> !m.getName().equals("<init>"))
                                    .forEach(method -> {
                                        boolean declaresGenericException = method.getThrowsClause().stream()
                                                .anyMatch(t ->
                                                        t.getRawType().getName().equals("java.lang.Exception"));
                                        if (declaresGenericException) {
                                            events.add(SimpleConditionEvent.violated(
                                                    javaClass,
                                                    String.format(
                                                            "LSP: %s.%s declares generic Exception - use specific"
                                                                    + " exceptions",
                                                            javaClass.getSimpleName(), method.getName())));
                                        }
                                    });
                        }
                    };

            ArchRule rule = classes()
                    .that()
                    .haveSimpleNameEndingWith("Service")
                    .and()
                    .areAnnotatedWith(Service.class)
                    .should(notDeclareGenericException)
                    .because("LSP: specific exceptions are required for substitutability");

            rule.check(classes);
        }

        /*
         * Scans method bytecode for instantiation of UnsupportedOperationException, which catches
         * both direct throws and throws via utility methods.
         */
        @Test
        void serviceImplementationsDoNotThrowUnsupportedOperationException() {
            ArchCondition<JavaClass> notThrowUnsupportedOperationException =
                    new ArchCondition<>("not throw UnsupportedOperationException") {
                        @Override
                        public void check(JavaClass javaClass, ConditionEvents events) {
                            javaClass.getMethods().stream()
                                    .filter(m -> m.getOwner().equals(javaClass))
                                    .filter(m -> !m.getName().startsWith("$"))
                                    .filter(m -> !m.getName().startsWith("lambda$"))
                                    .filter(m -> !m.getName().equals("<init>"))
                                    .forEach(method -> {
                                        boolean throwsUnsupported = method.getConstructorCallsFromSelf().stream()
                                                .anyMatch(call -> call.getTargetOwner()
                                                        .getName()
                                                        .equals("java.lang.UnsupportedOperationException"));

                                        if (throwsUnsupported) {
                                            events.add(SimpleConditionEvent.violated(
                                                    javaClass,
                                                    String.format(
                                                            "LSP: %s.%s throws UnsupportedOperationException -"
                                                                    + " indicates contract violation, consider interface"
                                                                    + " redesign",
                                                            javaClass.getSimpleName(), method.getName())));
                                        }
                                    });
                        }
                    };

            ArchRule rule = classes()
                    .that()
                    .haveSimpleNameEndingWith("Service")
                    .and()
                    .areAnnotatedWith(Service.class)
                    .should(notThrowUnsupportedOperationException)
                    .because("LSP: implementations must honor contracts, not refuse operations");

            rule.check(classes);
        }
    }
}
