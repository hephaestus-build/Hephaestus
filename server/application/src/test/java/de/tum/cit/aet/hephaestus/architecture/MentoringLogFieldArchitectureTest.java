package de.tum.cit.aet.hephaestus.architecture;

import static com.tngtech.archunit.core.domain.JavaClass.Predicates.belongToAnyOf;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAnyPackage;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.GeneralCodingRules.ACCESS_STANDARD_STREAMS;
import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.BASE_PACKAGE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.AccessTarget;
import com.tngtech.archunit.core.domain.JavaAccess;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.core.domain.JavaModifier;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.mentoring.conversations.ConversationMeters;
import de.tum.cit.aet.hephaestus.mentoring.conversations.telemetry.MentoringEventMetrics;
import de.tum.cit.aet.hephaestus.mentoring.conversations.telemetry.MentoringLog;
import de.tum.cit.aet.hephaestus.mentoring.conversations.telemetry.MentoringLogEvent;
import de.tum.cit.aet.hephaestus.mentoring.conversations.telemetry.MentoringLogField;
import de.tum.cit.aet.hephaestus.mentoring.conversations.telemetry.MentoringTrace;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.tracing.Tracer;
import java.time.Duration;
import java.util.Formatter;
import java.util.ResourceBundle;
import java.util.Set;
import java.util.Timer;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * Mentoring code uses the three typed telemetry emitters. Only the emitters use the telemetry libraries.
 *
 * <p>A producer may depend only on the packages and types that {@link #ALLOWED} names, minus the types that
 * {@link #JDK_WRITE_POINTS} refuses. It may not access {@code System.out} or {@code System.err}, or make an access that
 * {@link #WRITE_ACCESS} names. A new package changes the list in review, after a reviewer checks it for a method that writes
 * its argument to a log, a console, a meter or a span. The rule catches an ordinary log call; it does not stop a
 * deliberate detour through method handles, and it cannot see the message of an exception that the JDK prints.
 */
class MentoringLogFieldArchitectureTest extends HephaestusArchitectureTest {

    /**
     * The packages that a mentoring class may depend on. A package without a trailing {@code ..} excludes its
     * subpackages, so {@code java.util} excludes {@code java.util.logging}. The mentor's existing dependencies
     * outside these packages are listed in {@code mentoring-unapproved-types.txt}.
     */
    private static final String[] ALLOWED_PACKAGES = Stream.of(
                    "java.lang",
                    "java.lang.annotation",
                    "java.lang.invoke",
                    "java.lang.runtime",
                    "java.math",
                    "java.time..",
                    "java.util",
                    "java.util.function",
                    "java.util.regex",
                    "java.util.stream",
                    "org.jspecify.annotations",
                    "org.springframework.modulith",
                    // Published ports. Modulith checks callers and AssessmentBoundaryArchitectureTest
                    // separately restricts access to raw checks.
                    BASE_PACKAGE + ".ai.models.run.personal",
                    BASE_PACKAGE + ".mentoring.conversations.spi",
                    BASE_PACKAGE + ".accounts.account.spi",
                    BASE_PACKAGE + ".accounts.account.authority.spi",
                    BASE_PACKAGE + ".platform.privacy.spi",
                    BASE_PACKAGE + ".ai.usage.contract",
                    BASE_PACKAGE + ".ai.models.spi",
                    BASE_PACKAGE + ".context.actions.spi",
                    BASE_PACKAGE + ".reviews.[checks|findings|runs|triggers|workflows].spi",
                    BASE_PACKAGE + ".context.entities.items.contract",
                    BASE_PACKAGE + ".organizations.workspaces.authority.spi",
                    BASE_PACKAGE + ".organizations.workspaces.contract",
                    BASE_PACKAGE + ".organizations.workspaces.spi",
                    // API schema, JSON, validation, persistence and repository declarations.
                    "com.fasterxml.jackson.annotation",
                    "io.swagger.v3.oas.annotations..",
                    "jakarta.annotation",
                    "jakarta.persistence",
                    "jakarta.validation",
                    "jakarta.validation.constraints",
                    "org.hibernate.annotations",
                    "org.springframework.dao",
                    "org.springframework.data.jpa.repository",
                    "org.springframework.data.repository",
                    "org.springframework.data.repository.query",
                    // Component wiring, request mapping, scheduling and transactions.
                    "net.javacrumbs.shedlock.spring.annotation",
                    "org.springframework.boot.context.properties",
                    "org.springframework.context",
                    "org.springframework.core.annotation",
                    "org.springframework.scheduling.annotation",
                    "org.springframework.security.access.prepost",
                    "org.springframework.stereotype",
                    "org.springframework.transaction.annotation",
                    "org.springframework.transaction.support",
                    "org.springframework.validation.annotation",
                    "org.springframework.web.bind.annotation",
                    "tools.jackson.databind.node")
            .toArray(String[]::new);

    // These packages also contain sinks or implementation details. Admit only the named types.
    private static final Set<String> ALLOWED_TYPES = Set.of(
            "java.io.IOException",
            "java.io.Serializable",
            "java.io.UncheckedIOException",
            "java.nio.ByteBuffer",
            "java.nio.charset.Charset",
            "java.nio.charset.CharsetEncoder",
            "java.nio.charset.StandardCharsets",
            "java.security.MessageDigest",
            "java.security.NoSuchAlgorithmException",
            "java.sql.ResultSet",
            "java.util.concurrent.ConcurrentHashMap",
            "java.util.concurrent.ExecutorService",
            "java.util.concurrent.Executors",
            "java.util.concurrent.TimeUnit",
            "lombok.Generated",
            "org.springframework.beans.factory.ObjectProvider",
            "org.springframework.core.io.ClassPathResource",
            "org.springframework.http.HttpStatus",
            "org.springframework.http.ProblemDetail",
            "org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate",
            "org.springframework.jdbc.core.simple.JdbcClient",
            "org.springframework.jdbc.core.simple.JdbcClient$MappedQuerySpec",
            "org.springframework.jdbc.core.simple.JdbcClient$StatementSpec",
            "org.springframework.transaction.PlatformTransactionManager",
            "org.springframework.web.ErrorResponseException",
            "org.springframework.web.server.ResponseStatusException",
            "tools.jackson.core.JacksonException",
            "tools.jackson.databind.JsonNode",
            "tools.jackson.databind.ObjectMapper",
            // Shared contracts outside SPI packages. MentorCoreArchTest still checks who may dispatch.
            "de.tum.cit.aet.hephaestus.ai.usage.run.model.RunModelUsage",
            "de.tum.cit.aet.hephaestus.ai.models.run.model.RunModelCalls",
            "de.tum.cit.aet.hephaestus.ai.models.run.model.RunModelCalls$Answer",
            "de.tum.cit.aet.hephaestus.ai.models.run.model.RunModelCalls$Answer$Called",
            "de.tum.cit.aet.hephaestus.ai.models.run.model.RunModelCalls$Answer$Cut",
            "de.tum.cit.aet.hephaestus.ai.models.run.model.RunModelCalls$Answer$NoCall",
            "de.tum.cit.aet.hephaestus.ai.models.run.model.RunModelCalls$Answer$Refused",
            "de.tum.cit.aet.hephaestus.ai.models.run.model.RunModelCalls$Prompt",
            "de.tum.cit.aet.hephaestus.platform.runtime.ContinuingLifecycle",
            "de.tum.cit.aet.hephaestus.platform.runtime.Lifecycle",
            "de.tum.cit.aet.hephaestus.platform.runtime.RestoreHold",
            "de.tum.cit.aet.hephaestus.reviews.checks.spi.FeedbackDestination",
            // The question of a shared session for one review. It carries ids and a reason, and no result.
            "de.tum.cit.aet.hephaestus.reviews.disputes.contract.AnotherLook",
            "de.tum.cit.aet.hephaestus.reviews.disputes.contract.AnotherLook$Answer",
            "de.tum.cit.aet.hephaestus.reviews.disputes.contract.AnotherLook$Answer$Asked",
            "de.tum.cit.aet.hephaestus.reviews.disputes.contract.AnotherLook$Answer$Refused",
            "de.tum.cit.aet.hephaestus.reviews.disputes.contract.AnotherLook$Look",
            // What one person says against a Finding. The port carries their reason and writes no log.
            "de.tum.cit.aet.hephaestus.reviews.disputes.contract.FindingDisputes",
            "de.tum.cit.aet.hephaestus.reviews.disputes.contract.FindingDisputes$Said",
            // What an evaluation still waits for: the address of a session and its state. None of them logs.
            "de.tum.cit.aet.hephaestus.platform.testmode.ConditionalOnEvaluation",
            "de.tum.cit.aet.hephaestus.platform.testmode.EvaluationWork$Item",
            "de.tum.cit.aet.hephaestus.platform.testmode.EvaluationWork$Outside",
            "org.springframework.web.client.RestClientException",
            // How a question ends. The counters have a closed set of labels, and none of these writes a log.
            "de.tum.cit.aet.hephaestus.context.connections.contract.Unanswered",
            "de.tum.cit.aet.hephaestus.context.connections.contract.UnansweredMessages",
            "de.tum.cit.aet.hephaestus.context.connections.integrations.DeliveryId",
            "de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.QuestionMeters",
            "de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.QuestionMeters$Outcome",
            // The switches of Mentoring: who may change one, its audit record, and the tools of a connection. None of
            // them logs.
            "de.tum.cit.aet.hephaestus.accounts.account.access.EarlierPasskeyCheckSuffices",
            "de.tum.cit.aet.hephaestus.accounts.account.access.RequireOrganizationAdmin",
            "de.tum.cit.aet.hephaestus.accounts.account.principal.CurrentAccount",
            "de.tum.cit.aet.hephaestus.platform.audit.spi.AdminAction$MentoringChanged",
            "de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionTools",
            "de.tum.cit.aet.hephaestus.context.connections.integrations.Integration$Act",
            "de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException",
            "org.springframework.security.access.AccessDeniedException",
            // The link to the conversation in the app. It names a workspace and a message, and logs nothing.
            "de.tum.cit.aet.hephaestus.mentoring.conversations.ConversationAddress",
            "de.tum.cit.aet.hephaestus.platform.web.StorableText",
            "de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureException",
            "de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic",
            "de.tum.cit.aet.hephaestus.context.actions.outbox.ActionKind",
            "de.tum.cit.aet.hephaestus.context.actions.outbox.ActionRequest",
            "de.tum.cit.aet.hephaestus.context.actions.outbox.ActionRequest$Options",
            "de.tum.cit.aet.hephaestus.context.actions.outbox.ActionRevisions",
            "de.tum.cit.aet.hephaestus.context.actions.outbox.ActionState",
            "de.tum.cit.aet.hephaestus.context.actions.outbox.ActionStopReason",
            "de.tum.cit.aet.hephaestus.context.actions.outbox.AgentActions",
            "de.tum.cit.aet.hephaestus.context.actions.outbox.DeliveryKeys",
            "de.tum.cit.aet.hephaestus.context.actions.outbox.DeliveryKeys$Kind",
            "de.tum.cit.aet.hephaestus.context.actions.outbox.LaneAction",
            "de.tum.cit.aet.hephaestus.context.actions.outbox.RestoreScope$SourceTime",
            "de.tum.cit.aet.hephaestus.accounts.account.access.RateLimitExempt",
            "de.tum.cit.aet.hephaestus.accounts.account.access.RequiresRecentSignIn",
            "de.tum.cit.aet.hephaestus.accounts.account.access.RequiresRecentSignIn$When",
            "de.tum.cit.aet.hephaestus.platform.audit.AuditLedger",
            "de.tum.cit.aet.hephaestus.platform.audit.Audited",
            "de.tum.cit.aet.hephaestus.accounts.account.domain.Account$Status",
            "de.tum.cit.aet.hephaestus.accounts.account.people.People",
            "de.tum.cit.aet.hephaestus.accounts.account.people.People$AccountView",
            "de.tum.cit.aet.hephaestus.reviews.review.contract.ReadableWork",
            "de.tum.cit.aet.hephaestus.accounts.account.domain.AiChoice",
            "de.tum.cit.aet.hephaestus.platform.web.errors.MentoringProblems",
            // A personal reply goes out through the connection of the tool. None of these logs or counts.
            "de.tum.cit.aet.hephaestus.context.actions.egress.OutboundEgressGuard",
            "de.tum.cit.aet.hephaestus.ai.providers.runtime.SessionWaits",
            "de.tum.cit.aet.hephaestus.ai.providers.runtime.SessionWaits$BudgetChanged",
            "de.tum.cit.aet.hephaestus.ai.providers.runtime.SessionWaits$Changed",
            "de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionClients",
            "de.tum.cit.aet.hephaestus.context.connections.integrations.DirectReplies",
            "de.tum.cit.aet.hephaestus.context.connections.integrations.DirectReplies$Delivery",
            "de.tum.cit.aet.hephaestus.context.connections.integrations.DirectReplies$Place",
            "de.tum.cit.aet.hephaestus.context.connections.integrations.Integration",
            "de.tum.cit.aet.hephaestus.platform.web.errors.ProblemType",
            // A route of a workspace declares its scope, its role and its audit row. An entry of the settings audit is
            // a
            // record of the caller, and ConfigAuditSnapshotArchTest checks its fields.
            "de.tum.cit.aet.hephaestus.accounts.account.access.RecentSignInExempt",
            "de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditEntityType",
            "de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditEntry",
            "de.tum.cit.aet.hephaestus.platform.audit.spi.AuditLog",
            "de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditSnapshot",
            "de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireAtLeastWorkspaceAdmin",
            "de.tum.cit.aet.hephaestus.organizations.workspaces.context.TeamOnly",
            "de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext",
            "de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceScopedController",
            // A settings route answers with the state it holds and refuses a change of an older state.
            "org.springframework.http.ResponseEntity",
            "org.springframework.http.ResponseEntity$BodyBuilder",
            "de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException",
            "de.tum.cit.aet.hephaestus.platform.web.errors.PreconditionFailedException",
            "de.tum.cit.aet.hephaestus.platform.web.errors.PreconditionRequiredException",
            "de.tum.cit.aet.hephaestus.platform.web.EntityTagPrecondition",
            // A tool of the MCP server. The context holder logs only the ids of a workspace.
            "de.tum.cit.aet.hephaestus.accounts.signin.grants.McpScope",
            "de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTool",
            "de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpToolFor",
            "de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTools",
            "de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTools$Effect",
            "de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTools$Text",
            "io.modelcontextprotocol.spec.McpSchema$CallToolResult",
            "io.modelcontextprotocol.spec.McpSchema$Tool",
            "org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty",
            "tools.jackson.databind.json.JsonMapper",
            "de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContextHolder",
            "org.springframework.transaction.event.TransactionPhase",
            "org.springframework.transaction.event.TransactionalEventListener",
            // The sessions of the runtime. None of these types writes a call to a log, meter or span.
            "de.tum.cit.aet.hephaestus.ai.models.run.model.ModelRoute",
            "de.tum.cit.aet.hephaestus.ai.models.run.model.RunModelAdmission",
            "de.tum.cit.aet.hephaestus.ai.models.run.model.RunModelRoutes",
            "de.tum.cit.aet.hephaestus.ai.models.run.model.RunModelUse",
            "de.tum.cit.aet.hephaestus.platform.runtime.RuntimeClient",
            "de.tum.cit.aet.hephaestus.ai.models.runtime.SessionCallbacks",
            "de.tum.cit.aet.hephaestus.ai.models.runtime.SessionCallbacks$Binding",
            "de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections$ConnectionStatus",
            "de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectableTool",
            "de.tum.cit.aet.hephaestus.context.connections.integrations.ActionHandler$Location",
            "de.tum.cit.aet.hephaestus.context.connections.integrations.ActionInput$Address",
            "de.tum.cit.aet.hephaestus.context.connections.integrations.ActionInput$React",
            "de.tum.cit.aet.hephaestus.context.connections.integrations.ActionInput$Reach",
            // The closed names of an event and of a part of the work. Neither logs.
            "de.tum.cit.aet.hephaestus.context.connections.integrations.EventType",
            "de.tum.cit.aet.hephaestus.context.connections.integrations.PartType",
            "de.tum.cit.aet.hephaestus.context.connections.integrations.EventRouter$Destination",
            "de.tum.cit.aet.hephaestus.context.connections.integrations.EventRouter$Effect",
            "de.tum.cit.aet.hephaestus.context.connections.integrations.EventRouter$Facts",
            "de.tum.cit.aet.hephaestus.context.connections.integrations.EventRouter$Finding",
            "de.tum.cit.aet.hephaestus.context.connections.integrations.EventRouter$Route",
            "de.tum.cit.aet.hephaestus.context.connections.integrations.EventRouter$Routing",
            "de.tum.cit.aet.hephaestus.context.connections.integrations.Integration$Operation",
            "de.tum.cit.aet.hephaestus.context.connections.integrations.Integration$State",
            "de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts$Address",
            "de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts$Posted",
            "de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts$Told",
            "de.tum.cit.aet.hephaestus.context.connections.integrations.MessageId",
            "de.tum.cit.aet.hephaestus.context.connections.integrations.Observation",
            "de.tum.cit.aet.hephaestus.context.connections.integrations.Observation$Address",
            "de.tum.cit.aet.hephaestus.context.connections.integrations.Observation$Cause",
            "de.tum.cit.aet.hephaestus.context.connections.integrations.Observation$DirectInput",
            "de.tum.cit.aet.hephaestus.context.connections.integrations.Observation$DirectMessage",
            "de.tum.cit.aet.hephaestus.context.connections.integrations.Observation$Observed",
            "de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderVersion",
            "de.tum.cit.aet.hephaestus.context.connections.integrations.Requests$Principal",
            "de.tum.cit.aet.hephaestus.context.connections.integrations.Requests$Receiver",
            "de.tum.cit.aet.hephaestus.platform.testmode.EvaluationClockStep",
            "de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJob",
            "de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJob$Scope",
            "de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs",
            "de.tum.cit.aet.hephaestus.reviews.disputes.contract.AnotherLook$Revision$Observed",
            "de.tum.cit.aet.hephaestus.reviews.disputes.contract.AnotherLook$Revision$Reviewed",
            "de.tum.cit.aet.hephaestus.reviews.triggers.ReviewTriggers",
            "de.tum.cit.aet.hephaestus.context.queries.ObservedItems",
            "de.tum.cit.aet.hephaestus.context.evidence.WorkReads",
            "de.tum.cit.aet.hephaestus.context.evidence.WorkTools",
            "de.tum.cit.aet.hephaestus.context.evidence.WorkTools$Comparison",
            "de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind",
            "de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemVersion",
            "de.tum.cit.aet.hephaestus.mentoring.conversations.turn.ConversationAdmission",
            "de.tum.cit.aet.hephaestus.platform.persistence.events.EventPublicationStore",
            "de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO",
            "de.tum.cit.aet.hephaestus.platform.web.Storable",
            "de.tum.cit.aet.hephaestus.context.evidence.PinnedEvidence",
            "de.tum.cit.aet.hephaestus.context.evidence.PinnedSources$Access",
            "de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind",
            "de.tum.cit.aet.hephaestus.ai.models.run.model.ModelPin",
            "de.tum.cit.aet.hephaestus.ai.models.run.model.ModelTarget",
            "de.tum.cit.aet.hephaestus.ai.models.UsageFundingSource",
            "de.tum.cit.aet.hephaestus.ai.models.ModelLimits",
            "de.tum.cit.aet.hephaestus.mentoring.conversations.turn.exception.ConversationRefusedException",
            "de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest",
            "org.springframework.http.HttpStatusCode",
            "org.springframework.boot.autoconfigure.condition.ConditionalOnProperty",
            "org.springframework.context.ApplicationEventPublisher",
            "org.springframework.modulith.events.ApplicationModuleListener",
            // Which board reviews still wait for feedback, by id, and the kind of a refused write.
            "de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.OpenBoardFeedback",
            // The door of a shared session to that feedback, and the end of a wait. Neither writes a log.
            "de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.BoardFeedbackDoor",
            "de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.BoardFeedbackDoor$Answer",
            "de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.BoardFeedbackDoor$Waiting",
            "de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.BoardFeedbackDoor$Words",
            // The work that a tool no longer shows, by id and time.
            "de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.WorkForgotten",
            // Which results and items were erased, by id and time, and since when a person's work is gone.
            "de.tum.cit.aet.hephaestus.reviews.checks.contract.ChecksErased",
            "de.tum.cit.aet.hephaestus.context.evidence.ItemsErased",
            "de.tum.cit.aet.hephaestus.context.evidence.PersonWorkErased",
            "org.springframework.context.event.EventListener",
            // The lock of a workspace. It logs the ids of workspaces and the time of a long hold only.
            "de.tum.cit.aet.hephaestus.mentoring.conversations.ConversationContextFence",
            "org.hibernate.exception.ConstraintViolationException",
            "org.hibernate.exception.ConstraintViolationException$ConstraintKind",
            // Whose words a text rests on, and what a session looked at: ids, keys and times. None of them logs.
            "de.tum.cit.aet.hephaestus.context.evidence.EvidenceWriters$Writers",
            "de.tum.cit.aet.hephaestus.context.evidence.Looked",
            "de.tum.cit.aet.hephaestus.context.evidence.ShownWork",
            "de.tum.cit.aet.hephaestus.context.evidence.ShownWork$Shown",
            "de.tum.cit.aet.hephaestus.context.entities.items.evidence.SourceDependencies",
            "de.tum.cit.aet.hephaestus.reviews.checks.contract.FindingWriters",
            "de.tum.cit.aet.hephaestus.accounts.identities.spi.AccountIdentityQuery",
            // The published competencies and practices, as a goal or a feedback preference names them.
            "de.tum.cit.aet.hephaestus.learning.LearningEntries",
            "de.tum.cit.aet.hephaestus.learning.LearningEntries$Entry",
            // The name of the outcome of a goal. It never logs.
            "de.tum.cit.aet.hephaestus.learning.LearningEntries$OutcomeName",
            "de.tum.cit.aet.hephaestus.learning.LearningEntries$Version",
            "de.tum.cit.aet.hephaestus.learning.LearningState",
            "de.tum.cit.aet.hephaestus.learning.LearningType",
            "de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole",
            "de.tum.cit.aet.hephaestus.platform.security.SystemSecrets",
            "de.tum.cit.aet.hephaestus.platform.web.LabelDTO",
            "de.tum.cit.aet.hephaestus.platform.web.MentoringCopy",
            // What the app shows of the work, the feedback and the practices of one person: DTOs, references and reads.
            "de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference",
            "de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference$Visible",
            "de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef",
            "de.tum.cit.aet.hephaestus.context.queries.AdmittedWorkItemDTO",
            "de.tum.cit.aet.hephaestus.context.queries.AdmittedWorkService",
            "de.tum.cit.aet.hephaestus.context.queries.ItemRefDTO",
            "de.tum.cit.aet.hephaestus.context.queries.VisibleWork",
            "de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.DeliveredFeedback",
            "de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.RestingComment",
            "de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.dto.DeliveredFeedbackPracticeDTO",
            "de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.dto.DeliveredWorkFeedbackCopyDTO",
            "de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.dto.DeliveredWorkFeedbackDTO",
            "de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.dto.DeliveredWorkFeedbackItemDTO",
            "de.tum.cit.aet.hephaestus.reviews.review.ProductItemQuery",
            "de.tum.cit.aet.hephaestus.reviews.review.ProductReferenceQuery",
            // Whether a conversation may start, and with which model and budget. None of these logs or counts.
            "de.tum.cit.aet.hephaestus.accounts.account.access.RateLimit",
            "de.tum.cit.aet.hephaestus.accounts.account.access.RateLimited",
            "de.tum.cit.aet.hephaestus.ai.budgets.LlmBudgetBlockReason",
            "de.tum.cit.aet.hephaestus.ai.budgets.run.model.RunModelBudgets",
            "de.tum.cit.aet.hephaestus.ai.budgets.usage.LlmBudgetExhaustedException",
            "de.tum.cit.aet.hephaestus.ai.budgets.usage.LlmBudgetNotChosenException",
            "de.tum.cit.aet.hephaestus.ai.budgets.usage.LlmUnpricedUsageBlockedException",
            "de.tum.cit.aet.hephaestus.ai.models.ReasoningEffort",
            "de.tum.cit.aet.hephaestus.ai.models.run.model.AdmittedRunModel",
            "de.tum.cit.aet.hephaestus.ai.models.run.model.RunModelStarts",
            "de.tum.cit.aet.hephaestus.context.connections.contract.DirectMessageAnswers",
            "de.tum.cit.aet.hephaestus.context.connections.contract.DirectMessageAnswers$Refusal",
            // The export and the erasure of the rows of one person.
            "de.tum.cit.aet.hephaestus.platform.privacy.PersonRows",
            "de.tum.cit.aet.hephaestus.platform.privacy.PersonRows$Functions",
            // A live stream writes to the connection of its reader only, and closes that connection after a timeout.
            "jakarta.servlet.http.HttpServletResponse",
            "java.io.InterruptedIOException",
            "java.net.SocketTimeoutException",
            "java.net.StandardSocketOptions",
            "java.nio.channels.SocketChannel",
            "java.util.concurrent.ExecutionException",
            "java.util.concurrent.FutureTask",
            "java.util.concurrent.TimeoutException",
            "java.util.concurrent.locks.Lock",
            "org.apache.catalina.connector.Response",
            "org.apache.catalina.connector.ResponseFacade",
            "org.apache.coyote.AbstractProcessor",
            "org.apache.coyote.Response",
            "org.apache.tomcat.util.net.NioChannel",
            "org.apache.tomcat.util.net.SocketEvent",
            "org.apache.tomcat.util.net.SocketWrapperBase",
            "org.springframework.core.task.AsyncTaskExecutor",
            "org.springframework.http.server.ServerHttpResponse",
            "org.springframework.security.concurrent.DelegatingSecurityContextRunnable",
            "org.springframework.web.servlet.mvc.method.annotation.ResponseBodyEmitter",
            "org.springframework.web.servlet.mvc.method.annotation.ResponseBodyEmitter$DataWithMediaType",
            "org.springframework.web.servlet.mvc.method.annotation.SseEmitter",
            "org.springframework.web.servlet.mvc.method.annotation.SseEmitter$SseEventBuilder",
            "org.springframework.web.util.WebUtils",
            // Bean wiring.
            "org.springframework.beans.factory.annotation.Qualifier",
            "org.springframework.boot.context.properties.bind.DefaultValue");

    /**
     * The types of an allowed package that write a caller's value to a log or a console, that start a process whose
     * arguments the JDK can log, or that name a thread, whose name the JDK prints with an uncaught exception. A
     * mentoring class needs none of them.
     */
    private static final DescribedPredicate<JavaClass> JDK_WRITE_POINTS = belongToAnyOf(
            System.Logger.class,
            System.LoggerFinder.class,
            IO.class,
            Formatter.class,
            ProcessBuilder.class,
            Runtime.class,
            ThreadGroup.class,
            ResourceBundle.class,
            Thread.Builder.class,
            Thread.UncaughtExceptionHandler.class,
            Timer.class);

    /**
     * A call to, or a reference to, a method that prints a throwable, or that creates or renames a thread. ArchUnit's
     * stream condition sees only a direct call to {@code printStackTrace}, not a method reference. A mentoring class
     * may still read the current thread.
     */
    private static final DescribedPredicate<JavaAccess<?>> WRITE_ACCESS = DescribedPredicate.describe(
            "a method that prints a throwable or names a thread",
            access -> access.getTarget() instanceof AccessTarget.CodeUnitAccessTarget target
                    && ((target.getName().equals("printStackTrace")
                                    && target.getOwner().isAssignableTo(Throwable.class))
                            || (target.getOwner().isAssignableTo(Thread.class)
                                    && (target.getName().equals("<init>")
                                            || target.getName().equals("setName")))));

    private static final DescribedPredicate<JavaClass> IN_ALLOWED_PACKAGE =
            resideInAnyPackage(ALLOWED_PACKAGES).or(MentoringModules.CODE);

    private static final DescribedPredicate<JavaClass> ALLOWED =
            DescribedPredicate.describe("an approved dependency", (JavaClass type) -> {
                JavaClass base = type.getBaseComponentType();
                return base.isPrimitive()
                        || ALLOWED_TYPES.contains(base.getName())
                        || (IN_ALLOWED_PACKAGE.test(base) && !JDK_WRITE_POINTS.test(base));
            });

    private static final ArchCondition<JavaClass> RAW_DEPENDENCY = new ArchCondition<>("access an unapproved type") {
        @Override
        public void check(JavaClass owner, ConditionEvents events) {
            for (var dependency : owner.getDirectDependenciesFromSelf()) {
                var target = dependency.getTargetClass().getBaseComponentType();
                if (!ALLOWED.test(target)
                        && !emitterDependency(owner, target)
                        && !(MentoringModules.PERSON_DATA_ADAPTER.test(owner)
                                && PERSON_DATA_STORE_TYPES.test(target))) {
                    // A counter or registry declaration writes nothing. Count bindings only in the meter
                    // rule below. Keep all other accesses, including increments and constructor calls.
                    if (target.isEquivalentTo(Counter.class)
                            || target.isEquivalentTo(MeterRegistry.class)
                            || target.isEquivalentTo(Counter.Builder.class)) {
                        var accesses = dependency.convertTo(JavaAccess.class);
                        if (accesses.isEmpty() || accesses.stream().anyMatch(METER_WRITE_OUTSIDE_CONSTRUCTOR::test))
                            continue;
                    }
                    // Group declarations by type. Keep each call, field access and method reference distinct.
                    String detail = dependency.getSourceCodeLocation().getLineNumber() == 0
                            ? owner.getName() + " -> " + target.getName()
                            : dependency.getDescription();
                    events.add(SimpleConditionEvent.satisfied(owner, detail));
                }
            }
        }
    };

    /**
     * The packages that an adapter of the privacy SPI may also use: Spring JDBC, as the stores of the SPI do, its own
     * package, and the packages of the owners whose rows it exports or erases. A new owner needs a line here.
     */
    private static final DescribedPredicate<JavaClass> PERSON_DATA_STORE_TYPES = resideInAnyPackage(
                    "org.springframework.jdbc..",
                    BASE_PACKAGE + ".mentoring.privacy.adapter",
                    BASE_PACKAGE + ".mentoring.conversations.feedback",
                    BASE_PACKAGE + ".platform.runtime",
                    BASE_PACKAGE + ".reviews.[checks|disputes|findings].model",
                    BASE_PACKAGE + ".reviews.findings.report",
                    BASE_PACKAGE + ".context.queries",
                    BASE_PACKAGE + ".context.entities.items.spi")
            .and(DescribedPredicate.not(JDK_WRITE_POINTS));

    private static boolean emitterDependency(JavaClass owner, JavaClass target) {
        var targetPackage = target.getPackageName();
        if (owner.isEquivalentTo(MentoringLog.class)) return targetPackage.startsWith("org.slf4j");
        if (owner.isEquivalentTo(MentoringTrace.class)) return targetPackage.equals("io.micrometer.tracing");
        return (owner.isEquivalentTo(MentoringEventMetrics.class) || owner.isEquivalentTo(ConversationMeters.class))
                && targetPackage.equals("io.micrometer.core.instrument");
    }

    private static final DescribedPredicate<JavaAccess<?>> METER_WRITE_OUTSIDE_CONSTRUCTOR =
            DescribedPredicate.describe(
                    "bind a metric outside the constructor",
                    access -> access.getOrigin() instanceof JavaMethod
                            && access.getTargetOwner().getPackageName().startsWith("io.micrometer.core.instrument")
                            && !writesABoundMeter(access));

    /** One more of a counter, or one duration of a timer. Both meters got their name and labels when they were bound. */
    private static boolean writesABoundMeter(JavaAccess<?> access) {
        if (!(access.getTarget() instanceof AccessTarget.MethodCallTarget method)) return false;
        return (access.getTargetOwner().isAssignableTo(Counter.class)
                        && method.getName().equals("increment")
                        && method.getRawParameterTypes().isEmpty())
                || (access.getTargetOwner().isAssignableTo(io.micrometer.core.instrument.Timer.class)
                        && method.getName().equals("record")
                        && method.getRawParameterTypes().size() == 1
                        && method.getRawParameterTypes().getFirst().isEquivalentTo(Duration.class));
    }

    /** The Mentor's own code and its adapters of the privacy SPI, which log, write and count like the rest. */
    private static final DescribedPredicate<JavaClass> OWN_CODE =
            MentoringModules.CODE.or(MentoringModules.PERSON_DATA_ADAPTER);

    private static final ArchRule TYPED_TELEMETRY_ONLY = noClasses()
            .that(OWN_CODE)
            .should(RAW_DEPENDENCY)
            .because("only a typed emitter may use a telemetry library");

    private static final ArchRule NO_DIRECT_WRITES = noClasses()
            .that(OWN_CODE)
            .should(ACCESS_STANDARD_STREAMS)
            .orShould()
            .accessTargetWhere(WRITE_ACCESS)
            .because("mentoring logs, spans and meters use typed emitters that enforce the field class policy");

    private static final ArchRule METERS_BOUND_AT_CONSTRUCTION = noClasses()
            .that(OWN_CODE)
            .should()
            .accessTargetWhere(METER_WRITE_OUTSIDE_CONSTRUCTOR)
            .because("mentoring methods only write meters that already have their declared labels");

    @Test
    void shouldAvoidDirectWrites() {
        NO_DIRECT_WRITES.check(classes);
    }

    @Test
    void shouldUseTypedTelemetryEmitters() {
        LegacyBoundaryBaseline.assertRuleMatches(
                "mentoring-unapproved-types",
                TYPED_TELEMETRY_ONLY,
                classes,
                "Use the typed emitters for telemetry. Remove a dependency when its last use goes away");
    }

    @Test
    void shouldBindMetersAtConstruction() {
        LegacyBoundaryBaseline.assertRuleMatches(
                "mentoring-meter-bindings",
                METERS_BOUND_AT_CONSTRUCTION,
                classes,
                "Bind metrics at construction and increment the declared counter");
    }

    @Test
    void shouldOnlyExposeTypedEmitterInputs() {
        checkEmitterInputs(classes.get(MentoringLog.class));
        checkEmitterInputs(classes.get(MentoringTrace.class));
        checkEmitterInputs(classes.get(MentoringEventMetrics.class));
        checkEmitterInputs(classes.get(ConversationMeters.class), Duration.class);
    }

    private static void checkEmitterInputs(JavaClass emitter, Class<?>... codes) {
        var allowed = belongToAnyOf(
                        Class.class,
                        Throwable.class,
                        MentoringLogEvent.class,
                        MentoringLogField.class,
                        MeterRegistry.class,
                        Tracer.class)
                .or(belongToAnyOf(codes));
        assertThat(emitter.getCodeUnits())
                .filteredOn(unit -> !unit.getModifiers().contains(JavaModifier.PRIVATE))
                .allSatisfy(unit -> assertThat(unit.getRawParameterTypes())
                        .as("Inputs of %s", unit.getFullName())
                        .allMatch(type -> allowed.test(type.getBaseComponentType())));
    }

    @Test
    void shouldApprovePublishedPortsButNotTheirImplementations() {
        AllowlistEntries.assertEachNamesAClass(
                "ALLOWED_TYPES",
                ALLOWED_TYPES.stream()
                        .filter(name -> name.startsWith(BASE_PACKAGE + "."))
                        .toList(),
                classes);
        assertThat(ALLOWED.test(classes.get(OwnerScope.class))).isTrue();
        assertThat(ALLOWED.test(classes.get(Account.class))).isFalse();
    }

    /** The rule finds each write that the fixture makes: a library log call, a span, a meter and the JDK accesses. */
    @Test
    void shouldReportEveryTelemetryWriteInAMentoringPackage() {
        JavaClasses fixture = classesWithTests.that(
                DescribedPredicate.describe(
                        "the violation fixture",
                        type -> type.getName()
                                .equals(
                                        "de.tum.cit.aet.hephaestus.mentoring.conversations.telemetry.MentoringTelemetryViolationFixture")));
        assertThat(fixture).isNotEmpty();

        assertThatThrownBy(() -> TYPED_TELEMETRY_ONLY.check(fixture))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("calls method <org.slf4j.Logger.info(")
                .hasMessageContaining("calls method <io.opentelemetry.api.trace.Span.setAttribute(")
                .hasMessageContaining("calls method <io.micrometer.core.instrument.Counter.increment()>")
                .hasMessageContaining("calls method <io.micrometer.core.instrument.MeterRegistry.counter(")
                .hasMessageNotContaining("Counter$Builder.tag(")
                .hasMessageContaining("calls method <org.springframework.core.log.LogAccessor.info(")
                .hasMessageContaining("calls method <reactor.core.publisher.Mono.log(")
                .hasMessageContaining("calls method <java.lang.System$Logger.log(")
                .hasMessageContaining("calls method <java.lang.System$LoggerFinder.getLogger(")
                .hasMessageContaining("calls method <java.util.logging.Logger.info(")
                .hasMessageContaining("calls method <java.lang.IO.println(")
                .hasMessageContaining("calls constructor <java.util.Formatter.<init>(")
                .hasMessageContaining("calls method <java.lang.Thread$UncaughtExceptionHandler.uncaughtException(")
                .hasMessageContaining("calls method <java.lang.Thread$Builder$OfVirtual.name(")
                .hasMessageContaining("calls constructor <java.util.Timer.<init>(")
                .hasMessageContaining("calls constructor <java.lang.ProcessBuilder.<init>(")
                .hasMessageContaining("calls method <java.lang.Runtime.getRuntime()>")
                .hasMessageContaining("calls constructor <java.lang.ThreadGroup.<init>(")
                .hasMessageContaining("calls method <java.util.ResourceBundle.getBundle(");

        assertThatThrownBy(() -> NO_DIRECT_WRITES.check(fixture))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("references method <java.lang.Throwable.printStackTrace()>")
                .hasMessageContaining("gets field <java.lang.System.err>")
                .hasMessageContaining("calls constructor <java.lang.Thread.<init>(")
                .hasMessageContaining("calls method <java.lang.Thread.setName(");

        assertThatThrownBy(() -> METERS_BOUND_AT_CONSTRUCTION.check(fixture))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("calls method <io.micrometer.core.instrument.Counter$Builder.tag(");
        assertThatThrownBy(() -> fixture.forEach(MentoringLogFieldArchitectureTest::checkEmitterInputs))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("java.lang.String");
    }
}
