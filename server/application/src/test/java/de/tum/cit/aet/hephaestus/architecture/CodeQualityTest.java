package de.tum.cit.aet.hephaestus.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.fields;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.BASE_PACKAGE;
import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.GENERATED_GRAPHQL_PACKAGE;
import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.MAX_CONTROLLER_DEPENDENCIES;
import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.MAX_INTERFACE_METHODS;
import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.MAX_SERVICE_DEPENDENCIES;
import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.MAX_SERVICE_METHODS;
import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.MAX_SPI_METHODS;
import static de.tum.cit.aet.hephaestus.architecture.conditions.HephaestusConditions.haveAtMostBusinessMethods;
import static de.tum.cit.aet.hephaestus.architecture.conditions.HephaestusConditions.haveAtMostConstructorParameters;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaField;
import com.tngtech.archunit.core.domain.JavaModifier;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountAbsorptionContributor;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountErasureContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.platform.events.EventPublicationStore;
import de.tum.cit.aet.hephaestus.workspaces.redaction.TeamRedactionLockStatement;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.repository.Repository;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;
import org.springframework.web.bind.annotation.RestController;

/*
 * Code Quality Tests - Detect anti-patterns and code smells.
 *
 * These tests enforce quality standards:
 *
 *   God class detection (SRP violations)
 *   Constructor parameter limits
 *   Interface Segregation Principle
 *   Dependency Inversion patterns
 *
 *
 * All thresholds are defined in ArchitectureTestConstants.
 *
 */
class CodeQualityTest extends HephaestusArchitectureTest {
    private static final Map<String, Integer> CONTRACT_INTERFACE_METHODS = Map.of(
            "de.tum.cit.aet.hephaestus.work.spi.ItemDescriptor",
            9,
            // Main's sync contract moved across the Workspaces/Work boundary one to one; cycle cut B8b. The debt is
            // SyncTargetProvider, a composite of about 30 methods that this port serves.
            "de.tum.cit.aet.hephaestus.workspaces.spi.RepositorySyncScope",
            32);

    // Exact counts with the default methods, for published interfaces that are wide only because of them.
    private static final Map<String, Integer> PORT_METHODS = Map.of(
            "de.tum.cit.aet.hephaestus.agentruns.gateway.SandboxRunKind", 9,
            "de.tum.cit.aet.hephaestus.agentruns.run.AgentRunHandler", 10);

    // Exact counts: a contracted bean can only shrink.
    private static final Map<String, Integer> CONTRACT_BEAN_METHODS = Map.of(
            // Main's sync contract moved across the Workspaces/Work boundary one to one; cycle cut B8b. It implements
            // SyncTargetProvider, a composite of about 30 methods that the GitHub and GitLab adapters inject.
            "RepositorySyncTargets", 28);

    @Nested
    class GodClassTests {

        /*
         * Orchestrators that coordinate many sub-services may legitimately exceed the threshold, when their
         * collaborators do not group into a real responsibility; each exemption below carries its own justification.
         */
        @Test
        void beansHaveLimitedConstructorParams() {
            Set<String> orchestratorExceptions = Set.of(
                    "GitHubDataSyncService", // Coordinates the entity-specific sync services
                    "GitHubHistoricalBackfillService", // Coordinates multiple sync services for historical data
                    // backfill
                    "GitHubPullRequestSyncService", // Coordinates review, review comment, and project item sub-sync
                    // services
                    "WorkspaceProvisioningService", // Orchestrates provisioning across GitHub and GitLab providers
                    // A full provider-lifecycle orchestrator with broad ConnectionService usage —
                    // splitting it further scatters related logic without reducing coupling.
                    "WorkspaceRepositoryMonitorService",
                    // One ordered refusal chain: the first refusal wins. The chain needs about 17 separate facts.
                    // Grouping the approval and currentness reads into beans of their own would still leave it over.
                    "FeedbackGate",
                    // One operation: it reads each allowlisted section of the export bundle from that section's own
                    // source.
                    "ExportBundleAssembler",
                    // The GitLab twin of GitHubDataSyncService: each repository sync step needs its own service.
                    "GitLabRepositorySync");

            ArchRule rule = classes()
                    .that()
                    .areMetaAnnotatedWith(Component.class)
                    // A Spring Data repository interface declares one query per method and holds no logic.
                    .and()
                    .areNotInterfaces()
                    .should(haveAtMostConstructorParameters(MAX_SERVICE_DEPENDENCIES, orchestratorExceptions))
                    .because("God classes with many dependencies violate SRP and are hard to test");

            rule.check(classes);
        }

        @Test
        @DisplayName("Controllers have max 5 dependencies")
        void controllersAreThin() {
            ArchRule rule = classes()
                    .that()
                    .areMetaAnnotatedWith(RestController.class)
                    .should(haveAtMostConstructorParameters(MAX_CONTROLLER_DEPENDENCIES))
                    .because("Controllers should delegate to services, not orchestrate many dependencies");

            rule.check(classes);
        }

        /* Business methods exclude getters, setters, equals, hashCode, toString, and constructors. */
        @Test
        void beansHaveLimitedBusinessMethods() {
            Set<String> singleJobExceptions = Set.of(
                    // One handler for each SCM event that is an activity fact, each writing that fact the same way.
                    "ActivityEventListener",
                    // The one store of the outbox: every claim, lease, write fence and settlement of an agent_action
                    // goes through it.
                    "ActionStore",
                    // The one lease model of agent work: every transition a caller makes on agent_run goes through it
                    // (docs/contributor/agent-runs.mdx). Only the reaper writes runs on its own, for expired leases and
                    // overdue runs.
                    "AgentRuns",
                    // The one Slack Web API gateway. OutboundEgressArchitectureTest keeps every Slack SDK call in a
                    // declared gateway that consults the write guard, so a read split out of it would need a second
                    // gateway that guards reads.
                    "SlackMessageService",
                    // Its public methods are RepositorySyncScope, main's sync contract that RepositorySyncTargets
                    // reads across the Workspaces/Work boundary, and the RepositoryScopeProvider SPI.
                    "WorkspaceSyncTargetProvider");

            ArchRule rule = classes()
                    .that()
                    .areMetaAnnotatedWith(Component.class)
                    // A Spring Data repository interface declares one query per method and holds no logic.
                    .and()
                    .areNotInterfaces()
                    .should(haveAtMostBusinessMethods(MAX_SERVICE_METHODS, singleJobExceptions, CONTRACT_BEAN_METHODS))
                    .because("Beans with many methods violate SRP and should be split into focused beans");

            rule.check(classes);
        }
    }

    @Nested
    class MethodComplexityTests {

        private static final int MAX_METHOD_PARAMETERS = 6;

        @Test
        void methodsHaveLimitedParameters() {
            Set<String> allowedMethods = Set.of(
                    // Activity writes carry the event identity and its context through the SPI.
                    "ActivityEventService.record",
                    "ActivityRecorder.record",
                    // OAuth protocol endpoints bind each RFC 6749 parameter by its registered snake_case name.
                    "McpAuthorizationController.authorize",
                    "McpAuthorizationController.token");

            // Repository native SQL methods require individual @Param annotations and cannot use
            // parameter objects. These are atomic upsert operations that map directly to DB columns.
            Set<String> nativeSqlRepositoryMethods = Set.of(
                    "PracticeAdviceRevisionRepository.insertWritten",
                    "PracticeAdviceSourceRepository.insertSource",
                    "TeamAdviceRevisionRepository.insertWritten",
                    "TeamAdviceSourceRepository.insertSource",
                    "AgentActionRepository.insertAdmitted",
                    "AgentActionRepository.insertExecuting",
                    "ActivityEventRepository.insertIfAbsent",
                    "IssueRepository.upsertCore",
                    "PullRequestRepository.upsertCore",
                    "MilestoneRepository.insertIfAbsent",
                    "LabelRepository.insertIfAbsent",
                    "UserRepository.upsertUser",
                    "OrganizationRepository.upsert",
                    "CommitRepository.upsertCommit",
                    "CommitRepository.updateEnrichmentMetadata",
                    // Native INSERT ... ON CONFLICT DO NOTHING for an ingested Slack message; each column
                    // (workspace/team/channel/ts/thread_ts/author/member/text) is a distinct @Param.
                    "SlackMessageRepository.insertIfAbsent",
                    // Native durable-tombstone UPSERT (INSERT ... ON CONFLICT DO UPDATE); each column is a distinct
                    // @Param.
                    "SlackMessageRepository.tombstone",
                    // JPQL admin-audit query: each nullable filter needs its own @Param for the
                    // CAST(:from AS Instant) IS NULL null-handling — a param object can't express it.
                    "AuthEventRepository.findForAdmin",
                    // Atomic JPQL terminal transition; Spring Data query parameters must remain individually bound.
                    "SyncJobRepository.completeActiveJob",
                    // Each atomic ledger update binds its immutable scope, receipt and lease facts individually.
                    "FeedbackCopyRepository.confirmPosted",
                    "FeedbackCopyRepository.recordConversationDelivered",
                    "FeedbackCopyRepository.recordConversationOutcome",
                    "FeedbackRepository.recordFirstRead",
                    "ItemEventRepository.insertIfAbsent",
                    // Native INSERT ... ON CONFLICT DO NOTHING of a pairing request; each column is a distinct @Param.
                    "HostPairingRepository.insertIfAbsent",
                    // The one statement that selects and leases an event; each limit of the turn is a distinct @Param.
                    "ProviderEventRepository.claim",
                    "ItemEventRepository.insertUnresolvedIfAbsent",
                    // Each work-place lease and settle statement binds its scope, attempt and the clock's instant
                    // individually.
                    "MentorWorkPlaceRepository.leaseLive",
                    "MentorWorkPlaceRepository.leaseOrSkip",
                    "MentorWorkPlaceRepository.settle",
                    "ResultRepository.findReuseCandidate");

            ArchCondition<JavaClass> haveMethodsWithLimitedParams =
                    new ArchCondition<>("have methods with at most " + MAX_METHOD_PARAMETERS + " parameters") {
                        @Override
                        public void check(JavaClass javaClass, ConditionEvents events) {
                            javaClass.getMethods().stream()
                                    .filter(m -> m.getOwner().equals(javaClass))
                                    .filter(m -> !m.getName().startsWith("$"))
                                    .filter(m -> !m.getName().equals("<init>"))
                                    .filter(m -> !m.getName().startsWith("lambda$"))
                                    // Exclude static factory methods (common pattern for parameter objects)
                                    .filter(m -> !(m.getModifiers().contains(JavaModifier.STATIC)
                                            && (m.getName().equals("simple")
                                                    || m.getName().equals("of")
                                                    || m.getName().equals("from"))))
                                    .filter(m ->
                                            !allowedMethods.contains(javaClass.getSimpleName() + "." + m.getName()))
                                    // Native SQL methods require @Param per column and cannot use parameter objects
                                    .filter(m -> !nativeSqlRepositoryMethods.contains(
                                            javaClass.getSimpleName() + "." + m.getName()))
                                    .filter(m -> m.getModifiers().contains(JavaModifier.PUBLIC))
                                    .forEach(method -> {
                                        int paramCount =
                                                method.getRawParameterTypes().size();
                                        if (paramCount > MAX_METHOD_PARAMETERS) {
                                            events.add(SimpleConditionEvent.violated(
                                                    javaClass,
                                                    String.format(
                                                            "COMPLEXITY: %s.%s has %d parameters (max %d) - consider"
                                                                    + " parameter object",
                                                            javaClass.getSimpleName(),
                                                            method.getName(),
                                                            paramCount,
                                                            MAX_METHOD_PARAMETERS)));
                                        }
                                    });
                        }
                    };

            ArchRule rule = classes()
                    .that()
                    .resideInAPackage(BASE_PACKAGE + "..")
                    .and()
                    .resideOutsideOfPackage(GENERATED_GRAPHQL_PACKAGE)
                    .and()
                    .areNotAnonymousClasses()
                    .and()
                    .areNotMemberClasses()
                    .should(haveMethodsWithLimitedParams)
                    .because("Too many parameters indicates complex methods needing refactoring");

            rule.check(classes);
        }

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
                    new ArchCondition<>("be in security, credentials, auth, app, common, or connections.scm package") {
                        @Override
                        public void check(JavaClass javaClass, ConditionEvents events) {
                            String packageName = javaClass.getPackageName();
                            boolean isInAppropriatePackage = packageName.contains(".app")
                                    || packageName.contains(".auth")
                                    || packageName.contains(".security")
                                    || packageName.contains(".credentials")
                                    || packageName.contains(".common")
                                    || packageName.contains(".connections.scm");

                            if (!isInAppropriatePackage) {
                                events.add(SimpleConditionEvent.violated(
                                        javaClass,
                                        String.format(
                                                "%s handles tokens but is not in"
                                                        + " app/auth/security/credentials/common/connections.scm package",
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
    class InterfaceSegregationTests {

        @Test
        void interfacesHaveLimitedMethods() {
            ArchCondition<JavaClass> haveLimitedMethods =
                    new ArchCondition<>("have at most " + MAX_INTERFACE_METHODS + " methods") {
                        @Override
                        public void check(JavaClass javaClass, ConditionEvents events) {
                            // Skip Spring Data repositories - they have many default methods
                            if (javaClass.isAssignableTo(Repository.class)) {
                                return;
                            }

                            // Skip Spring Data query-projection interfaces (interfaces nested inside a repository):
                            // these are data carriers shaped by a query's SELECT list, not behavioural interfaces, so
                            // the
                            // ISP "small interface" rule does not apply (same rationale as the generated-model
                            // exclusion).
                            if (javaClass
                                    .getEnclosingClass()
                                    .map(enclosing -> enclosing.isAssignableTo(Repository.class))
                                    .orElse(false)) {
                                return;
                            }

                            int methodCount = (int) javaClass.getMethods().stream()
                                    .filter(m -> !m.getModifiers().contains(JavaModifier.STATIC))
                                    .filter(m -> m.getModifiers().contains(JavaModifier.ABSTRACT))
                                    .count();

                            Integer contracted = CONTRACT_INTERFACE_METHODS.get(javaClass.getName());
                            int limit = contracted == null ? MAX_INTERFACE_METHODS : contracted;
                            if (methodCount > limit || (contracted != null && methodCount != contracted)) {
                                events.add(SimpleConditionEvent.violated(
                                        javaClass,
                                        String.format(
                                                "%s has %d abstract methods (max %d) - ISP violation",
                                                javaClass.getSimpleName(), methodCount, limit)));
                            }
                        }
                    };

            ArchRule rule = classes()
                    .that()
                    .areInterfaces()
                    .and()
                    .resideInAPackage(BASE_PACKAGE + "..")
                    .and()
                    .resideOutsideOfPackage(GENERATED_GRAPHQL_PACKAGE)
                    .should(haveLimitedMethods)
                    .because("Interfaces should be small and focused (ISP)");

            rule.check(classes);
        }

        /*
         * Width = abstract + default instance methods. Counting only abstract
         * methods would let an interface hide its true surface behind default no-op
         * bodies — a default no-op is still part of the contract every caller can invoke, so it
         * counts toward ISP width exactly like an abstract method. Static and private (helper)
         * methods are excluded — they are not part of the implementable contract.
         *
         * Applies to every published interface; each contracted interface has an exact budget.
         */
        @Test
        void spiInterfacesAreFocused() {
            ArchCondition<JavaClass> beFocused =
                    new ArchCondition<>("have at most " + MAX_SPI_METHODS + " abstract+default methods") {
                        @Override
                        public void check(JavaClass javaClass, ConditionEvents events) {
                            int methodCount = (int) javaClass.getMethods().stream()
                                    .filter(m -> !m.getModifiers().contains(JavaModifier.STATIC))
                                    .filter(m -> !m.getModifiers().contains(JavaModifier.PRIVATE))
                                    .count();

                            Integer contracted = PORT_METHODS.getOrDefault(
                                    javaClass.getName(), CONTRACT_INTERFACE_METHODS.get(javaClass.getName()));
                            int limit = contracted == null ? MAX_SPI_METHODS : contracted;
                            if (methodCount > limit || (contracted != null && methodCount != contracted)) {
                                events.add(SimpleConditionEvent.violated(
                                        javaClass,
                                        String.format(
                                                "SPI %s has %d abstract+default methods (max %d) - split interface",
                                                javaClass.getSimpleName(), methodCount, limit)));
                            }
                        }
                    };

            ArchRule rule = classes()
                    .that(PublishedTypes.PORT_INTERFACES)
                    .should(beFocused)
                    .because("SPI interfaces should be minimal");

            rule.check(classes);
        }
    }

    @Nested
    class DependencyInversionTests {

        /* ObjectProvider is a valid way to break cycles, but new usages must justify themselves below. */
        @Test
        void objectProviderUsageIsLimited() {
            Set<String> knownCycleBreakers = Set.of(
                    "EvidenceFolderPersonDataCatalog", // The executor is worker-only; resolving lifecycle/handlers
                    // eagerly would recurse through evidence preparation into this mounted-store hook.
                    "FairRetryPostProcessor", // A static BeanPostProcessor must not initialize JDBC/serializer beans
                    // early.
                    "AccountPurger", // PersonDataService's registry includes CoreAccountPersonDataCatalog, which
                    // depends on this purger; resolve the erasure coordinator after initialization.
                    "LlmModelCapabilityProbe", // Catalog controllers remain available without the agent runtime;
                    // no provider call occurs when its proxy gateway is absent.
                    "MembershipService", // Reads exist on every role; PeopleRegistryService is server-only.
                    "ElevationRefusingRoutes", // The workspace filter is built before the handler mapping.
                    "ProviderSyncLocks", // A provider sync's callers exist on every role; PeopleRegistryService is
                    // server-only.
                    "OtherLinks", // Exists on every role; PeopleRegistryService is
                    // server-only.
                    "MembershipAudit", // MemberRemovalContributor is implemented by project, which is server-only; on
                    // another role no module keeps an admin's removal
                    "PracticeService", // Only deletion needs TeamReviewSetupService, which exists on the server role.
                    "ResultQueriesImpl", // Persistence slices load this repository fragment without the
                    // capture-role ResultFreshness bean, required only by source-filtered reads.
                    "ConnectionPurgeContributor", // Exists wherever workspaces are purged; ProviderTeardown is
                    // server-only.
                    "ExactPersonIdentityResolver",
                    "OutlinePersonSourceIdentityContributor", // Permission reads suppression, whose registry includes
                    // this source.
                    "GitLabWorkspaceInitializationService", // Optional GitLab beans gated by @ConditionalOnProperty
                    "GitLabCredentialHealthFilter", // Breaks WebClient builder -> health -> connection strategies ->
                    // GitLab clients -> builder
                    "GitLabWebhookService", // Optional GitLab beans gated by @ConditionalOnProperty
                    "GitLabUserService", // Always present for the GitLab processors; its GraphQL client beans exist
                    // only
                    // when GitLab is enabled (@ConditionalOnProperty)
                    "SlackJoinAdapter", // Settles joins on the server even when the Slack client is disabled.
                    "SlackReplyDeleteAdapter", // Settles an erasure's reply deletes on the server even when the
                    // Slack integration is disabled: the reply is then listed for the administrator.
                    "PracticesPersonDataCatalog", // SlackReplyDeletion exists only while Slack is enabled; without
                    // it the erasure freezes no reply, and the administrator resolves the replies.
                    "SlackReplyDeletionPersonDataStore", // The same optional Slack port, read when a preview freezes.
                    "SlackConsentAdapter", // Settles consent on the server even when the Slack client is disabled.
                    "SlackNoticeAdapter", // Account-link blocks exist only while the Slack integration is enabled.
                    "MentorSlackEffectAdapter", // Slack transport and links are optional. A build without the
                    // runtime proof must leave these actions for a replica that can settle them.
                    "FeedbackSendQueue", // Breaks the queue -> card command settlement -> queue cycle; a cancelled
                    // send ends without its adapter, so the queue settles the open command itself
                    "SlackTokenAnswerRecorder", // Breaks the Slack client -> this recorder -> removal -> Slack
                    // connection strategy -> Slack client cycle; the removal is also server-only
                    "SlackPostAdapter", // Breaks the executor -> its adapters -> this adapter -> projector ->
                    // executor cycle; the projector exists only with Slack (@ConditionalOnProperty)
                    "HistoricalBackfillScheduler", // Optional GitLab backfill service gated by @ConditionalOnProperty
                    "GitHubWorkspaceDataSyncTrigger", // Lazy-loads GitHubDataSyncService + SyncTargetProvider to break
                    // the same circular reference WorkspaceProvisioningAdapter
                    // handled; the workspace-side trigger sits on the GitHub adapter
                    // post-SPI extraction
                    "WorkspaceScopedTables", // EntityManagerFactory is consumed transitively by
                    // HibernatePropertiesCustomizer — lazy lookup breaks the EMF<->tenancy
                    // startup cycle (see WorkspaceScopedTables javadoc)
                    "GitLabConnectionSyncStateProvider", // Rate-limit tracker is conditional with the GitLab runtime
                    // beans
                    "OutlineConnectionSyncStateProvider", // Rate-limit tracker (OutlineRateLimitTracker) is
                    // @ConditionalOnProperty(outline.enabled) — same
                    // optional-bean break as the GitLab provider
                    "SecurityConfig", // InstalledClientRegistry is server-role only; the CORS configuration
                    // it contributes origins to is built on every runtime role
                    "ConnectionErasures", // Breaks the circular reference with each module that erases its rows
                    // and also reads connections
                    "ProviderResourceRepairs", // Adapters are server-role beans; migration mode does not dispatch
                    // provider operations.
                    "GitLabResourceAdapter", // The client is conditional on GitLab runtime; without it a removal waits
                    // for authorization.
                    "SlackResourceAdapter", // SlackOAuthClient is conditional on Slack being enabled; without it a
                    // removal waits for authorization.
                    "OutlineResourceAdapter", // The client is conditional on Outline runtime; without it a removal
                    // waits for authorization.
                    "TurnContextLoads", // Context loaders are optional beans of each integration; a server
                    // without one, or with Git mirrors off, still serves the folder's documents
                    "MentorEffectProofs", // MentorEvidenceBasis has no implementation yet; an absent port proves no
                    // answer
                    "MessageKindRules", // MentorEvidenceBasis has no implementation yet, and a build without
                    // the Mentor lacks PersonalModelAdmission; an absent port admits no route and commits no answer
                    "ConversationBasis", // Redaction runs on every role. Only the server can check submitted team work
                    // through TeamEvidenceAccess.
                    "TeamDiscussionReader", // TeamQuestionAnswers is the mentor's port; a server without it shows
                    // no answer state
                    "TeamQuestionService", // TeamQuestionAnswers is the mentor's port; a server without it stores
                    // no question
                    "TeamQuestionWithdrawals", // The same port; a question is still emptied without it
                    "PersonalTurnCommitments", // PersonalCommitments has no implementation until MENTOR-B's typed
                    // read is wired; an absent reader leaves the commitments section empty
                    "PersonalDispatchGrant", // PersonalAttemptLeases is server-only; an absent port grants no personal
                    // call
                    "PersonalCallChecks", // The same server-only lease port; an absent port sends no personal call
                    "PersonalModelAdmissionAdapter", // RunModelCalls is agent-runtime only; without it no personal
                    // model is set up, so readiness and the call agree
                    "InstanceLlmSettingsService", // LlmSettingsAudit's sole impl is @ConditionalOnServerRole, but this
                    // service is also consumed by the ungated Workspace{Llm}Service pair
                    // (BYO gate check) which load on every runtime role
                    "LlmCallPoolService", // Same port as InstanceLlmSettingsService; the ungated
                    // WorkspaceLlmModelController reads a model's pool on every runtime role
                    "ReviewHealthService" // ReviewDispatchHolds is agent-runtime only; a server without the agent
                    // runtime reports the queue stall without its dispatch hold counts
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
         * The person-data boundary: accounts.privacy, the adapters each module registers through its SPI
         * or as an account lifecycle contributor, and the callers of the copy fence's leased session. They export,
         * absorb and erase across every module's tables, including tables without an entity, and
         * PersonalDataMapArchTest holds their SQL to the personal-data map.
         */
        private static final DescribedPredicate<JavaClass> PERSON_DATA_BOUNDARY = DescribedPredicate.describe(
                "the person-data boundary",
                javaClass -> javaClass.getPackageName().startsWith(BASE_PACKAGE + ".accounts.privacy")
                        || javaClass.isAssignableTo(
                                JavaClass.Predicates.resideInAPackage(BASE_PACKAGE + ".accounts.privacy.spi.."))
                        || javaClass.isAssignableTo(AccountErasureContributor.class)
                        || javaClass.isAssignableTo(AccountAbsorptionContributor.class)
                        || javaClass.getDirectDependenciesFromSelf().stream()
                                .anyMatch(dependency ->
                                        dependency.getTargetClass().isEquivalentTo(PersonDataCopyFence.Lease.class)));

        /*
         * Spring's JDBC templates and clients run SQL that neither the tenancy statement inspector nor the
         * repository query rules can see. Configuration hands them to libraries. platform.persistence, the
         * released migrations and the two named classes hold the schema infrastructure that has to run outside a
         * repository's transaction, and the person-data boundary has its own guard.
         */
        @Test
        void rawSqlLivesInRepositories() {
            noClasses()
                    .that()
                    .resideInAPackage(BASE_PACKAGE + "..")
                    .and()
                    .resideOutsideOfPackages(
                            BASE_PACKAGE + ".platform.persistence..",
                            BASE_PACKAGE + ".core.database..",
                            BASE_PACKAGE + ".core.privacy..")
                    .and()
                    .doNotBelongToAnyOf(EventPublicationStore.class, TeamRedactionLockStatement.class)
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
