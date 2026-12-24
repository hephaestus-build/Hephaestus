package de.tum.cit.aet.hephaestus.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaAnnotation;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaModifier;
import java.lang.annotation.Annotation;
import java.util.Arrays;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.test.autoconfigure.json.JsonTest;
import org.springframework.boot.test.context.PropertyMapping;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient;
import org.springframework.context.annotation.Import;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.BootstrapWith;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.BeanOverride;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoBeans;

class SpringTestContextArchitectureTest extends HephaestusArchitectureTest {

    private static final Map<String, String> FULL_CONTEXT_ASSIGNMENTS = Map.ofEntries(
            assignment("operations.evaluation.EvaluationDisabledIntegrationTest", "evaluation-disabled"),
            assignment("operations.evaluation.EvaluationIntegrationTest", "evaluation-enabled"),
            assignment("reviews.job.ReviewJobEventListenerIntegrationTest", "review-enqueue-atomicity"),
            assignment("workspaces.RepositoryProviderScopeIntegrationTest", "repository-provider-scope"),
            assignment("workspaces.ManualRepositoryAuthorityIntegrationTest", "manual-repository-authority"),
            assignment("workspaces.WorkspaceRepositoryCoverageIntegrationTest", "repository-coverage"),
            assignment("workspaces.GitLabWorkspaceCreationIntegrationTest", "gitlab-workspace-creation"),
            assignment("workspaces.WorkspacePurgeIntegrationTest", "gitlab-workspace-creation"),
            assignment("StartupBudgetIntegrationTest", "startup"),
            assignment("connections.ConnectionsStartsAloneIntegrationTest", "connections-alone"),
            assignment("connections.SixthToolIntegrationTest", "sixth-tool"),
            assignment("connections.WithdrawnToolIntegrationTest", "withdrawn-tool"),
            assignment("AgentRuntimeOffIntegrationTest", "agent-off-e2e"),
            assignment("mentor.feedback.FeedbackRecipientRowSecurityIntegrationTest", "recipient-row-security"),
            assignment("accounts.privacy.PersonDataRecoveryStartupIntegrationTest", "erasure-recovery"),
            assignment("accounts.PersonalGoalIntegrationTest", "personal-goal-export-race"),
            assignment("accounts.privacy.PersonOutlineCopiesIntegrationTest", "outline-enabled"),
            assignment("accounts.privacy.LeftoverOutlineErasureIntegrationTest", "outline-enabled"),
            assignment("mentor.conversation.OutlineSourceErasureIntegrationTest", "outline-enabled"),
            assignment("mentor.conversation.TeamQuestionIntegrationTest", "team-question-answers"),
            assignment("mentor.runtime.TeamQuestionAnswerIntegrationTest", "team-question-answer-turn"),
            assignment("accounts.privacy.PrivacyJournalOutageIntegrationTest", "privacy-journal-bucket"),
            assignment("accounts.privacy.PrivacyJournalReplyIntegrationTest", "privacy-journal-bucket"),
            assignment(
                    "accounts.privacy.PrivacyJournalConfiguredBucketIntegrationTest",
                    "privacy-journal-configured-bucket"),
            assignment("accounts.privacy.S3PrivacyJournalStoreIntegrationTest", "privacy-journal-bucket"),
            assignment("mentor.weeklydigest.WeeklyDigestIntegrationTest", "review-evidence-freshness"),
            assignment("agentruns.practice.live.PracticeScriptLiveLlmTest", "practice-script-live"),
            assignment("reviews.review.ReviewEndToEndIntegrationTest", "review-end-to-end"),
            assignment("reviews.review.ScanEndToEndFixtures", "scan-end-to-end"),
            assignment("reviews.review.teamwork.TeamReviewJourneyIntegrationTest", "team-review-journey"),
            assignment("accounts.auth.clientsession.ClientSessionConcurrencyIntegrationTest", "dev-login"),
            assignment("accounts.auth.clientsession.ClientSessionIntegrationTest", "dev-login"),
            assignment("accounts.auth.consent.ConsentSignInBootstrapIntegrationTest", "consent-sign-in"),
            assignment("accounts.auth.dev.DevLoginIntegrationTest", "dev-login"),
            assignment("accounts.auth.oauth.OidcSignInIntegrationTest", "oidc-test-issuer"),
            assignment("accounts.auth.mcp.McpAuthorizationConformanceIntegrationTest", "dev-login"),
            assignment("workspaces.project.HostClientSessionIntegrationTest", "dev-login"),
            assignment("workspaces.project.HostPairingIntegrationTest", "dev-login"),
            assignment("reviews.project.HostPrivateReviewControllerIntegrationTest", "dev-login"),
            assignment("reviews.project.HostReviewControllerIntegrationTest", "dev-login"),
            assignment("workspaces.project.HostPairingRateLimitIntegrationTest", "host-pairing-rate-limits"),
            assignment("workspaces.project.HostSessionRotationIntegrationTest", "dev-login"),
            assignment("work.project.HostSubmissionControllerIntegrationTest", "dev-login"),
            assignment("work.project.HostSubmissionRateLimitIntegrationTest", "host-submission-rate-limits"),
            assignment("accounts.auth.mcp.McpPasskeyConsentIntegrationTest", "required-passkeys"),
            assignment("accounts.auth.mcp.McpTokenRestRefusalIntegrationTest", "mcp-audience-overlap"),
            assignment("practices.mcp.McpInsightToolsIntegrationTest", "dev-login"),
            assignment("practices.mcp.McpPracticeToolsIntegrationTest", "dev-login"),
            assignment("workspaces.mcp.McpWriteToolsIntegrationTest", "dev-login"),
            assignment("workspaces.project.mcp.McpTeamProjectToolIntegrationTest", "dev-login"),
            assignment("accounts.auth.webauthn.PasskeyLifecycleIntegrationTest", "required-passkeys"),
            assignment("accounts.auth.webauthn.TestInstanceAssuranceIntegrationTest", "test-instance-assurance"),
            assignment("connections.inbox.ProviderEventContentionIntegrationTest", "outline-enabled"),
            assignment("connections.connection.oauth.SlackOAuthCallbackConflictIntegrationTest", "slack-signed"),
            assignment("work.sync.api.SyncControllerIntegrationTest", "sync-controller-focused"),
            assignment("practices.repository.PracticeRepositorySyncIntegrationTest", "practice-repository-checkout"),
            assignment("work.registry.DeclaredWebhookRoutesIntegrationTest", "outline-enabled"),
            assignment("work.conformance.InboundDeliveryContract", "outline-origin"),
            assignment("work.outline.OutlineFrameworkRegistrationIntegrationTest", "outline-enabled"),
            assignment("work.outline.collection.OutlineCollectionAdminControllerIntegrationTest", "outline-enabled"),
            assignment("work.outline.lifecycle.OutlineDisconnectErasureIntegrationTest", "outline-enabled"),
            assignment("work.outline.lifecycle.OutlineWebhookAddressIntegrationTest", "outline-enabled"),
            assignment("connections.connection.ConnectionProblemActionIntegrationTest", "connection-problem-actions"),
            assignment(
                    "connections.provider.outline.connection.OutlineDisconnectEffectsIntegrationTest",
                    "outline-enabled"),
            assignment(
                    "connections.provider.outline.connection.OutlineConnectionAdminControllerIntegrationTest",
                    "outline-origin"),
            assignment("connections.connection.ConnectionAccessIntegrationTest", "outline-enabled"),
            assignment("work.outline.item.DocumentItemSourceIntegrationTest", "outline-origin"),
            assignment("mentor.conversation.host.TurnContextOutlineSourceIntegrationTest", "outline-origin"),
            assignment("work.outline.sync.OutlineDocumentSyncIntegrationTest", "outline-enabled"),
            assignment("work.outline.sync.OutlineAuthorshipErasureIntegrationTest", "outline-enabled"),
            assignment("work.scm.domain.item.ScmItemSourceIntegrationTest", "scm-source-currentness"),
            assignment("work.scm.github.BaseGitHubLiveIntegrationTest", "github-live"),
            assignment(
                    "connections.provider.github.installation.GitHubUninstallProviderResourceCleanupIntegrationTest",
                    "outline-enabled"),
            assignment(
                    "connections.provider.github.installation.GitHubInstallationAdoptionIntegrationTest",
                    "github-installation-adoption"),
            assignment(
                    "connections.connection.oauth.GitHubOAuthCallbackIntegrationTest", "github-installation-adoption"),
            assignment("connections.provider.github.installation.GitHubFirstSyncIntegrationTest", "github-first-sync"),
            assignment(
                    "connections.provider.github.installation.GitHubReconnectAfterDisconnectIntegrationTest",
                    "github-reconnect"),
            assignment(
                    "connections.provider.gitlab.credential.GitLabTokenLifecycleIntegrationTest",
                    "gitlab-token-lifecycle"),
            assignment(
                    "connections.provider.gitlab.webhook.GitLabWebhookIngressIntegrationTest",
                    "provider-event-receiver-spy"),
            assignment("work.scm.gitlab.workspace.GitLabWorkspaceEventRoutingIntegrationTest", "gitlab-event-routing"),
            assignment(
                    "work.scm.workspace.gitlab.GitLabStoppedProjectServiceIntegrationTest", "gitlab-stopped-project"),
            assignment("mentor.slack.SlackConsentLifecycleE2EIntegrationTest", "slack-lifecycle"),
            assignment("mentor.slack.channel.SlackChannelAdminControllerIntegrationTest", "slack-signed"),
            assignment("mentor.slack.channel.SlackChannelRemovalLockOrderIntegrationTest", "slack-signed"),
            assignment("connections.provider.slack.connection.SlackScopesControllerIntegrationTest", "slack-signed"),
            assignment("mentor.slack.interactivity.SlackClickIntegrationTest", "slack-signed"),
            assignment("mentor.slack.item.SlackThreadProjectionIntegrationTest", "slack-ingest"),
            assignment("mentor.slack.item.ThreadItemSourceIntegrationTest", "slack-enabled"),
            assignment("mentor.slack.preferences.SlackPersonalContextGrantIntegrationTest", "slack-signed"),
            assignment("mentor.slack.preferences.SlackUserPreferencesAfterDisconnectIntegrationTest", "slack-signed"),
            assignment("mentor.conversation.host.SlackTurnReadsNoAppEntryIntegrationTest", "slack-signed"),
            assignment("mentor.conversation.host.SlackTurnDocumentsIntegrationTest", "slack-signed"),
            assignment("mentor.slack.webhook.SlackMentorIngressIntegrationTest", "slack-signed"),
            assignment("delivery.notification.AccountSecurityEmailIntegrationTest", "email-capture"),
            assignment("delivery.notification.RoleChangeEmailIntegrationTest", "email-capture"),
            assignment("delivery.notification.WorkspaceAlertEmailIntegrationTest", "email-capture"),
            assignment("delivery.notification.ClosedWorkspaceEmailsIntegrationTest", "email-capture"),
            assignment("delivery.notification.email.EmailAdminControllerIntegrationTest", "email-capture"),
            assignment("delivery.notification.NotificationPublicationFairnessIntegrationTest", "registry-fairness"),
            assignment("reviews.acrossworkspace.PracticesAcrossWorkspaceIntegrationTest", "review-standing"),
            assignment("mentor.feedback.AbstractFeedbackIntegrationTest", "feedback-source-facts"),
            assignment("mentor.feedback.AbstractFeedbackDeliveryIntegrationTest", "review-feedbackdelivery"),
            assignment("reviews.adapter.EvidenceDeliveryAuthorizationIntegrationTest", "review-delivery-authorization"),
            assignment("mentor.feedback.FeedbackGateIntegrationTest", "review-feedbackgate"),
            assignment("reviews.handler.PublicReviewEligibilityIntegrationTest", "review-feedbackgate"),
            assignment("mentor.feedback.FeedbackPreparationReceiptIntegrationTest", "review-preparation-receipt"),
            assignment("mentor.feedback.TeamReviewJobPathsIntegrationTest", "review-preparation-receipt"),
            assignment("mentor.feedback.CardOfReplacedFeedbackIntegrationTest", "review-preparation-receipt"),
            assignment("mentor.feedback.CardCommandNotYetAvailableIntegrationTest", "review-preparation-receipt"),
            assignment("mentor.feedback.CardCommandPostExactIntegrationTest", "review-preparation-receipt"),
            assignment("mentor.feedback.CardCommandReverseIntegrationTest", "review-preparation-receipt"),
            assignment("mentor.feedback.CardReadStatesIntegrationTest", "feedback-card-evidence"),
            assignment("mentor.feedback.FeedbackHistoryQueryIntegrationTest", "review-feedbackhistoryquery"),
            assignment("mentor.feedback.FeedbackPrivateHistoryIntegrationTest", "review-privatehistory"),
            assignment("mentor.feedback.FeedbackReviewControllerIntegrationTest", "review-feedbackreviewcontroller"),
            assignment("reviews.groupdetail.PracticeGroupReviewHistoryIntegrationTest", "review-evidence"),
            assignment("reviews.reviewoutput.ReviewResultListVisibilityIntegrationTest", "review-evidence"),
            assignment("reviews.trace.ReviewTraceIntegrationTest", "review-evidence"),
            assignment("reviews.profile.PracticeProfileReviewIntegrationTest", "review-evidence"),
            assignment("operations.research.ResearchDisclosureControllerIntegrationTest", "research-disclosure-http"),
            assignment("reviews.review.AbstractResultAdmissionIntegrationTest", "review-resultadmission"),
            assignment("reviews.result.OwnWithdrawnFeedbackIntegrationTest", "review-evidence"),
            assignment("reviews.review.WorkAcrossWorkspacesIntegrationTest", "review-evidence"),
            assignment("reviews.result.MigratedHistoryReadIntegrationTest", "review-migrated-history"),
            assignment("reviews.profile.PracticeProfileReadCostIntegrationTest", "review-migrated-history-freshness"),
            assignment("reviews.profile.PracticeProfileOverviewIntegrationTest", "review-migrated-history"),
            assignment("reviews.result.ResultHistoryIntegrationTest", "review-resulthistory"),
            assignment("reviews.review.DisabledIntegrationHistoryIntegrationTest", "review-disabled-integrations"),
            assignment("reviews.review.RequestedReviewReuseIntegrationTest", "requested-source-reuse"),
            assignment("reviews.review.ReviewOperationalViewsIntegrationTest", "review-reviewoperationalviews"),
            assignment("reviews.review.ReviewTimingFactsIntegrationTest", "review-reviewtimingfacts"),
            assignment("practices.review.feedbackmode.FeedbackModeReviewIntegrationTest", "review-feedbackmodereview"),
            assignment("reviews.scan.ScanReportIntegrationTest", "review-scanreport"),
            assignment("reviews.review.TeamContentCanarySweepIntegrationTest", "review-content-canary-sweep"),
            assignment("reviews.review.ReviewContentStateIntegrationTest", "review-detail-version-race"),
            assignment("platform.logging.ScrapeContractIntegrationTest", "scrape-contract"),
            assignment("performance.SignedInApiReadCostIntegrationTest", "signed-in-read-cost"),
            assignment("operations.productfeedback.ProductFeedbackEmailIntegrationTest", "email-capture"),
            assignment("operations.productfeedback.ProductFeedbackUpdateEmailIntegrationTest", "email-capture"),
            assignment(
                    "operations.productfeedback.AbstractProductFeedbackFilingIntegrationTest",
                    "product-feedback-github"),
            assignment(
                    "operations.productfeedback.PrivateDestinationOutOfWorkspacesIntegrationTest",
                    "product-feedback-private-withdrawal"),
            assignment("testconfig.BaseIntegrationTest", "base"),
            assignment("testconfig.RealAuthIntegrationTest", "real-auth"));

    private static final Map<String, String> FULL_CONTEXT_JUSTIFICATIONS = Map.ofEntries(
            Map.entry("evaluation-disabled", "default server with a collector to prove evaluation stays off"),
            Map.entry("evaluation-enabled", "isolated server with a controlled clock, durable queues and a collector"),
            Map.entry(
                    "privacy-journal-bucket",
                    "switches the journal bucket between a real MinIO endpoint and an outage"
                            + " while using the real database and erasure service"),
            Map.entry(
                    "privacy-journal-configured-bucket",
                    "the journal bucket named by its documented settings, with the server's own S3 store behind a gate"
                            + " that holds a write"),
            Map.entry(
                    "review-enqueue-atomicity",
                    "real review transaction and event listener with an injected fault before queue creation"),
            Map.entry(
                    "review-end-to-end",
                    "real server and worker roles, claim, capture, gateway, proxy and admission with only the sandbox container and the model provider stubbed"),
            Map.entry(
                    "team-review-journey",
                    "real sign-in and editor sessions over HTTP with the agent runtime of the same server, with only the"
                            + " sandbox container and the model provider stubbed"),
            Map.entry(
                    "scan-end-to-end",
                    "real scan request, pin, driver, Git capture, gateway, proxy, admission and report with only the"
                            + " sandbox container, the model provider, and the repository's remote and credential"
                            + " stubbed"),
            Map.entry("base", "shared PostgreSQL, HTTP, security, review fixtures and application acceptance context"),
            Map.entry(
                    "gitlab-workspace-creation",
                    "real workspace creation and purge, persisted group identity and endpoint validation with only the answers of GitLab to the group confirmation and to the setup requests controlled"),
            Map.entry(
                    "erasure-recovery",
                    "real production recovery, manifest binding and lifecycle ordering before scheduler and consumer startup"),
            Map.entry(
                    "team-question-answers",
                    "real question route, tenancy, locks and erasure with a recording mentor port in place of the"
                            + " mentor's own"),
            Map.entry(
                    "team-question-answer-turn",
                    "real claim, read, send fence and commit of a team question's answer, with one fixed review route"
                            + " and a discussion port that hides a chosen result from the members"),
            Map.entry(
                    "review-detail-version-race",
                    "real review detail route with person-data suppression spied to end the submitted version between"
                            + " the detail's availability read and its attribution check"),
            Map.entry(
                    "personal-goal-export-race",
                    "real account HTTP and export worker with a pause after assembling the export or reading the goal"),
            Map.entry(
                    "repository-provider-scope",
                    "real SQL provider, tenant and monitor lifetime enforcement with controlled GitLab transport and sync orchestration boundary"),
            Map.entry(
                    "manual-repository-authority",
                    "real encrypted credentials, connection lifecycle, tenant SQL and item directory with both provider transports controlled for denial and held-response proofs"),
            Map.entry(
                    "repository-coverage",
                    "real installation and token monitor coverage with only the token repository confirmation transport controlled"),
            Map.entry(
                    "consent-sign-in",
                    "real cookie and installed-client sign-in with the production consent" + " interceptor enabled"),
            Map.entry("dev-login", "dev-login feature-property behavior"),
            Map.entry(
                    "host-pairing-rate-limits",
                    "the auth rate limits on, with a small pairing and code entry budget, which the test profile turns"
                            + " off for every other class"),
            Map.entry(
                    "host-submission-rate-limits",
                    "the auth rate limits on and dev login, with a small budget for the editor host acts of one"
                            + " signed-in account; a pairing budget this small would refuse the sign-ins of the"
                            + " test"),
            Map.entry(
                    "mcp-audience-overlap",
                    "a web-app audience equal to one workspace's MCP resource, to prove that the REST API refuses MCP"
                            + " client tokens by their claims"),
            Map.entry(
                    "email-capture",
                    "shared configured sender identity and captured SMTP boundary for"
                            + " durable delivery and HTTP authorization"),
            Map.entry(
                    "registry-fairness",
                    "real event publication registry and redelivery order with a test listener that fails on demand"),
            Map.entry("github-live", "explicitly selected live GitHub profile and credentials"),
            Map.entry(
                    "product-feedback-private-withdrawal",
                    "real private-destination withdrawal and manual-add races with a repository identity lookup spy"),
            Map.entry(
                    "product-feedback-github",
                    "real product feedback rows, erasure, admin HTTP and captured admin email with only the"
                            + " GitHub issue transport controlled"),
            Map.entry(
                    "gitlab-event-routing",
                    "real provider inbox scope consumer with GitLab discovery, webhook and sync"
                            + " held at the API boundary"),
            Map.entry(
                    "gitlab-stopped-project",
                    "real stop receipts, kept items, encrypted credentials, connection locks and source deletion with only the GitLab transport that confirms a manual Add controlled"),
            Map.entry(
                    "gitlab-token-lifecycle",
                    "real credential storage, lifecycle locks and attention with only"
                            + " irreversible upstream token rotation mocked"),
            Map.entry("outline-enabled", "enabled Outline integration wiring"),
            Map.entry(
                    "sixth-tool",
                    "the adapter beans of a tool that shared code does not know, to prove that it needs no edit there"),
            Map.entry(
                    "withdrawn-tool",
                    "only the settings of that tool, so that a stored connection can be read and ended without its adapter"),
            Map.entry(
                    "connection-problem-actions",
                    "Outline enabled and a Slack app configured, so an admin can take the offered action of every tool"),
            Map.entry(
                    "github-installation-adoption",
                    "the default admin-only workspace creation policy, with the GitHub App's own installation read stubbed"),
            Map.entry(
                    "github-reconnect",
                    "a workspace creation policy that lets an installation create a workspace, with the GitHub App's own"
                            + " installation read stubbed"),
            Map.entry(
                    "github-first-sync",
                    "real connections, installation events and sync jobs on one monitoring thread, with only the"
                            + " provider reads of the sync controlled"),
            Map.entry("outline-origin", "enabled Outline integration wiring with two allowed document origins"),
            Map.entry(
                    "practice-script-live",
                    "worker role with the real LLM proxy and mocked Kubernetes orchestration, calling live models"),
            Map.entry("real-auth", "real OAuth and authentication wiring without test security"),
            Map.entry(
                    "signed-in-read-cost",
                    "real cookie authentication over seeded small and large workspaces, counting the SQL of each signed-in read"),
            Map.entry(
                    "test-instance-assurance",
                    "explicit operator-disabled assurance with real signed stale browser sessions, native role and CSRF enforcement, and saved workspace policies"),
            Map.entry(
                    "research-disclosure-http",
                    "real signed browser and installed-client tokens with configured research consent, unconditional fresh-passkey authorization, and persisted disclosure fixtures"),
            Map.entry(
                    "required-passkeys",
                    "mandatory instance-admin policy with real signed cookies, WebAuthn signatures, database-backed recovery,"
                            + " and MCP consent by dev-login accounts"),
            Map.entry(
                    "review-disabled-integrations",
                    "persisted mixed-provider history and real timing reads with Slack and Outline adapters disabled"),
            Map.entry(
                    "review-delivery-authorization",
                    "real stored result and problem proof with only current source access controlled"),
            Map.entry(
                    "review-standing",
                    "shared review fixture with evidence and result-source authorization controlled, because the"
                            + " fixture records no capture custody"),
            Map.entry(
                    "review-evidence",
                    "shared review fixture with the neutral evidence authorization boundary"
                            + " controlled for exact visibility assertions"),
            Map.entry(
                    "review-evidence-freshness",
                    "retired weekly digest history visibility with evidence authorization and explicit current source fingerprints"
                            + " for synthetic work"),
            Map.entry(
                    "review-migrated-history-freshness",
                    "profile read costs with source access and explicit current source fingerprints for synthetic work"),
            Map.entry(
                    "review-feedbackgate",
                    "real feedback eligibility with only source capture and evidence"
                            + " authorization boundaries controlled"),
            Map.entry(
                    "review-feedbackdelivery",
                    "real feedback receipts and recovery with irreversible delivery and"
                            + " readiness boundaries controlled"),
            Map.entry(
                    "review-preparation-receipt",
                    "real preparation and page projection with developer identity, visibility and pattern eligibility controlled"),
            Map.entry(
                    "review-feedbackhistoryquery",
                    "real persisted history with exact private/public source permissions" + " controlled"),
            Map.entry(
                    "review-privatehistory",
                    "real private history, routing and person-copy custody with only native SCM boundaries controlled"),
            Map.entry(
                    "review-feedbackmodereview",
                    "real feedback mode inheritance with runtime attempt authority" + " controlled"),
            Map.entry(
                    "review-feedbackreviewcontroller",
                    "real authenticated feedback routes with item display labels" + " controlled"),
            Map.entry(
                    "review-migrated-history",
                    "real persisted historical reads with only current SCM source access controlled"),
            Map.entry(
                    "review-content-canary-sweep",
                    "real routes and content audience guard with the source check, history custody, one job's"
                            + " runtime and the sandbox owner check controlled"),
            Map.entry(
                    "review-resultadmission",
                    "real transactional result admission with controlled runtime attempts,"
                            + " budget and custody boundaries"),
            Map.entry(
                    "review-resulthistory",
                    "real persisted result history with runtime and source permission" + " boundaries controlled"),
            Map.entry(
                    "review-reviewoperationalviews",
                    "real operational HTTP product views with worker runtime facts" + " controlled"),
            Map.entry(
                    "review-reviewtimingfacts",
                    "real retained product timing and bounded percentile queries with"
                            + " provider merge facts controlled"),
            Map.entry("feedback-source-facts", "real feedback rows and delivery with controlled current source facts"),
            Map.entry(
                    "feedback-card-evidence",
                    "real card reads, egress gate and practice modes with controlled current source facts and shown"
                            + " result evidence"),
            Map.entry(
                    "requested-source-reuse",
                    "real requested-review reuse with runtime, custody and current source facts controlled"),
            Map.entry(
                    "review-scanreport",
                    "real scan report membership, marks and visibility with runtime/person" + " boundaries controlled"),
            Map.entry(
                    "scm-source-currentness",
                    "real native SCM capture and current-row reconciliation with a listener spy"
                            + " for transactional rollback and durable retry"),
            Map.entry("provider-event-receiver-spy", "the provider event receiver spied to fail the inbox write"),
            Map.entry(
                    "scrape-contract", "the series of a server with backups at start, before other classes add meters"),
            Map.entry("slack-enabled", "real Slack item resolution with a fixed review model binding"),
            Map.entry("slack-ingest", "enabled Slack ingest wiring with its review-submission spy"),
            Map.entry("slack-lifecycle", "agent submission boundary override"),
            Map.entry("slack-signed", "enabled signed Slack HTTP wiring"),
            Map.entry(
                    "oidc-test-issuer",
                    "a test OpenID Connect issuer on one loopback port that the egress guard admits, and a bootstrap"
                            + " admin list, so a sign-in runs over real HTTP"),
            Map.entry("startup", "production main-method startup instrumentation"),
            Map.entry(
                    "connections-alone",
                    "only the modules that Connections declares, with a stand-in for each question to a module above"),
            Map.entry("agent-off-e2e", "E2E profile precedence with agent jobs off and no Kubernetes Pod metadata"),
            Map.entry(
                    "recipient-row-security",
                    "its own database with the conversation tables under owner policies, on a one-connection pool"),
            Map.entry("sync-controller-focused", "controlled sync provider and runner behavior"),
            Map.entry(
                    "practice-repository-checkout",
                    "a fixture checkout and monitored repository, so Sync now reads a practice repository through the"
                            + " controller"));

    private static final Set<String> SPRING_BOOT_TESTS = names(
            "connections.ConnectionsStartsAloneIntegrationTest",
            "operations.evaluation.EvaluationIntegrationTest",
            "StartupBudgetIntegrationTest",
            "AgentRuntimeOffIntegrationTest",
            "mentor.feedback.FeedbackRecipientRowSecurityIntegrationTest",
            "testconfig.BaseIntegrationTest",
            "testconfig.RealAuthIntegrationTest");

    private static final Set<String> JSON_TESTS = names(
            "connections.MultiVersionFixtureTest",
            "connections.provider.outline.client.OutlineApiFixtureDeserializationTest",
            "connections.provider.outline.client.OutlineDeserializationToleranceTest");

    private static final Set<String> DATA_JPA_TESTS = names(
            "accounts.auth.clientsession.ClientSessionMigratedSchemaTest",
            "platform.schema.ProductionSchemaContractIntegrationTest");

    private static final Set<String> DYNAMIC_PROPERTY_TESTS = names(
            "connections.ConnectionsStartsAloneIntegrationTest",
            "accounts.privacy.PrivacyJournalConfiguredBucketIntegrationTest",
            "operations.evaluation.EvaluationDisabledIntegrationTest",
            "operations.evaluation.EvaluationIntegrationTest",
            "StartupBudgetIntegrationTest",
            "AgentRuntimeOffIntegrationTest",
            "mentor.feedback.FeedbackRecipientRowSecurityIntegrationTest",
            "reviews.review.ReviewEndToEndIntegrationTest",
            "reviews.review.ScanEndToEndFixtures",
            "reviews.review.teamwork.TeamReviewJourneyIntegrationTest",
            "accounts.privacy.PersonDataRecoveryStartupIntegrationTest",
            "agentruns.practice.live.PracticeScriptLiveLlmTest",
            "accounts.auth.clientsession.ClientSessionMigratedSchemaTest",
            "platform.schema.ProductionSchemaContractIntegrationTest",
            "work.scm.gitlab.workspace.GitLabWorkspaceEventRoutingIntegrationTest",
            "mentor.feedback.FeedbackPrivateHistoryIntegrationTest",
            "testconfig.BaseIntegrationTest",
            "testconfig.RealAuthIntegrationTest");

    private static final Set<String> PROPERTY_SOURCE_TESTS = names(
            "work.registry.DeclaredWebhookRoutesIntegrationTest",
            "connections.provider.github.installation.GitHubInstallationAdoptionIntegrationTest",
            "connections.connection.oauth.GitHubOAuthCallbackIntegrationTest",
            "accounts.auth.webauthn.TestInstanceAssuranceIntegrationTest",
            "accounts.auth.webauthn.PasskeyLifecycleIntegrationTest",
            "accounts.auth.clientsession.ClientSessionConcurrencyIntegrationTest",
            "accounts.auth.clientsession.ClientSessionIntegrationTest",
            "accounts.auth.consent.ConsentSignInBootstrapIntegrationTest",
            "accounts.auth.dev.DevLoginIntegrationTest",
            "accounts.auth.oauth.OidcSignInIntegrationTest",
            "accounts.auth.mcp.McpAuthorizationConformanceIntegrationTest",
            "accounts.auth.mcp.McpPasskeyConsentIntegrationTest",
            "accounts.auth.mcp.McpTokenRestRefusalIntegrationTest",
            "workspaces.project.HostClientSessionIntegrationTest",
            "workspaces.project.HostPairingIntegrationTest",
            "workspaces.project.HostPairingRateLimitIntegrationTest",
            "workspaces.project.HostSessionRotationIntegrationTest",
            "reviews.project.HostPrivateReviewControllerIntegrationTest",
            "reviews.project.HostReviewControllerIntegrationTest",
            "work.project.HostSubmissionControllerIntegrationTest",
            "work.project.HostSubmissionRateLimitIntegrationTest",
            "accounts.privacy.PersonDataRecoveryStartupIntegrationTest",
            "accounts.privacy.PersonOutlineCopiesIntegrationTest",
            "accounts.privacy.LeftoverOutlineErasureIntegrationTest",
            "mentor.conversation.OutlineSourceErasureIntegrationTest",
            "practices.mcp.McpInsightToolsIntegrationTest",
            "practices.mcp.McpPracticeToolsIntegrationTest",
            "workspaces.mcp.McpWriteToolsIntegrationTest",
            "workspaces.project.mcp.McpTeamProjectToolIntegrationTest",
            "connections.inbox.ProviderEventContentionIntegrationTest",
            "connections.connection.oauth.SlackOAuthCallbackConflictIntegrationTest",
            "work.conformance.InboundDeliveryContract",
            "work.outline.OutlineFrameworkRegistrationIntegrationTest",
            "work.outline.collection.OutlineCollectionAdminControllerIntegrationTest",
            "connections.connection.ConnectionProblemActionIntegrationTest",
            "connections.provider.outline.connection.OutlineDisconnectEffectsIntegrationTest",
            "connections.provider.outline.connection.OutlineConnectionAdminControllerIntegrationTest",
            "connections.connection.ConnectionAccessIntegrationTest",
            "work.outline.item.DocumentItemSourceIntegrationTest",
            "work.outline.lifecycle.OutlineDisconnectErasureIntegrationTest",
            "work.outline.lifecycle.OutlineWebhookAddressIntegrationTest",
            "mentor.conversation.host.TurnContextOutlineSourceIntegrationTest",
            "work.outline.sync.OutlineDocumentSyncIntegrationTest",
            "work.outline.sync.OutlineAuthorshipErasureIntegrationTest",
            "connections.provider.github.installation.GitHubUninstallProviderResourceCleanupIntegrationTest",
            "mentor.slack.SlackConsentLifecycleE2EIntegrationTest",
            "mentor.slack.channel.SlackChannelAdminControllerIntegrationTest",
            "mentor.slack.channel.SlackChannelRemovalLockOrderIntegrationTest",
            "connections.provider.slack.connection.SlackScopesControllerIntegrationTest",
            "mentor.slack.interactivity.SlackClickIntegrationTest",
            "mentor.slack.item.SlackThreadProjectionIntegrationTest",
            "mentor.slack.item.ThreadItemSourceIntegrationTest",
            "mentor.slack.preferences.SlackPersonalContextGrantIntegrationTest",
            "mentor.slack.preferences.SlackUserPreferencesAfterDisconnectIntegrationTest",
            "mentor.conversation.host.SlackTurnReadsNoAppEntryIntegrationTest",
            "mentor.conversation.host.SlackTurnDocumentsIntegrationTest",
            "mentor.slack.webhook.SlackMentorIngressIntegrationTest",
            "delivery.notification.AccountSecurityEmailIntegrationTest",
            "delivery.notification.RoleChangeEmailIntegrationTest",
            "delivery.notification.WorkspaceAlertEmailIntegrationTest",
            "delivery.notification.ClosedWorkspaceEmailsIntegrationTest",
            "delivery.notification.email.EmailAdminControllerIntegrationTest",
            "platform.logging.ScrapeContractIntegrationTest",
            "performance.SignedInApiReadCostIntegrationTest",
            "operations.research.ResearchDisclosureControllerIntegrationTest",
            "reviews.review.DisabledIntegrationHistoryIntegrationTest",
            "reviews.review.ScmEventReviewIntegrationTest$QuietWindow",
            "reviews.review.teamwork.TeamReviewJourneyIntegrationTest",
            "operations.productfeedback.ProductFeedbackEmailIntegrationTest",
            "operations.productfeedback.ProductFeedbackUpdateEmailIntegrationTest",
            "operations.productfeedback.AbstractProductFeedbackFilingIntegrationTest",
            "operations.productfeedback.PrivateDestinationOutOfWorkspacesIntegrationTest",
            "testconfig.BaseIntegrationTest",
            "testconfig.RealAuthIntegrationTest");

    // Its context runs the worker's poller, which would claim the review jobs of later classes in an unsharded run.
    private static final Set<String> DIRTY_CONTEXT_TESTS = names(
            // Its journal bucket closes with the class, so no later class may reuse its context.
            "accounts.privacy.PrivacyJournalConfiguredBucketIntegrationTest",
            "operations.evaluation.EvaluationDisabledIntegrationTest",
            "operations.evaluation.EvaluationIntegrationTest",
            "reviews.review.ReviewEndToEndIntegrationTest",
            "reviews.review.ScanEndToEndFixtures",
            "reviews.review.teamwork.TeamReviewJourneyIntegrationTest");

    private static final Set<String> CONTEXT_ANNOTATIONS = Set.of(
            "ActiveProfiles",
            "ContextConfiguration",
            "ContextHierarchy",
            "DirtiesContext",
            "Import",
            "MockitoBean",
            "MockitoBeans",
            "MockitoSpyBean",
            "MockitoSpyBeans",
            "SpringBootTest",
            "TestPropertySource",
            "WebAppConfiguration");

    /** Spring reads these through any depth of meta-annotation, as `@AutoConfigureWebTestClient` does. */
    private static final Set<Class<? extends Annotation>> CONTEXT_META_ANNOTATIONS = Set.of(
            ActiveProfiles.class,
            BootstrapWith.class,
            ContextConfiguration.class,
            Import.class,
            ImportAutoConfiguration.class,
            PropertyMapping.class,
            TestPropertySource.class);

    private static final Set<String> MOCKITO_BEAN_TESTS = names(
            "accounts.privacy.PrivacyJournalOutageIntegrationTest",
            "accounts.privacy.PrivacyJournalReplyIntegrationTest",
            "accounts.privacy.S3PrivacyJournalStoreIntegrationTest",
            "mentor.feedback.FeedbackRecipientRowSecurityIntegrationTest",
            "practices.repository.PracticeRepositorySyncIntegrationTest",
            "platform.logging.ScrapeContractIntegrationTest",
            "operations.productfeedback.AbstractProductFeedbackFilingIntegrationTest",
            "operations.productfeedback.PrivateDestinationOutOfWorkspacesIntegrationTest",
            "reviews.job.ReviewJobEventListenerIntegrationTest",
            "agentruns.practice.live.PracticeScriptLiveLlmTest",
            "reviews.review.ReviewEndToEndIntegrationTest",
            "reviews.review.ScanEndToEndFixtures",
            "reviews.review.teamwork.TeamReviewJourneyIntegrationTest",
            "platform.runtime.AgentRuntimeWithoutCluster",
            "workspaces.ManualRepositoryAuthorityIntegrationTest",
            "workspaces.WorkspaceRepositoryCoverageIntegrationTest",
            "reviews.adapter.EvidenceDeliveryAuthorizationIntegrationTest",
            "mentor.weeklydigest.WeeklyDigestIntegrationTest",
            "reviews.handler.PublicReviewEligibilityIntegrationTest",
            "reviews.result.MigratedHistoryReadIntegrationTest",
            "reviews.profile.PracticeProfileReadCostIntegrationTest",
            "reviews.profile.PracticeProfileOverviewIntegrationTest",
            "connections.provider.gitlab.credential.GitLabTokenLifecycleIntegrationTest",
            "work.scm.gitlab.workspace.GitLabWorkspaceEventRoutingIntegrationTest",
            "work.scm.workspace.gitlab.GitLabStoppedProjectServiceIntegrationTest",
            "mentor.slack.SlackConsentLifecycleE2EIntegrationTest",
            "mentor.slack.item.ThreadItemSourceIntegrationTest",
            "reviews.acrossworkspace.PracticesAcrossWorkspaceIntegrationTest",
            "mentor.feedback.AbstractFeedbackDeliveryIntegrationTest",
            "mentor.feedback.FeedbackGateIntegrationTest",
            "mentor.feedback.FeedbackPreparationReceiptIntegrationTest",
            "mentor.feedback.TeamReviewJobPathsIntegrationTest",
            "mentor.feedback.CardOfReplacedFeedbackIntegrationTest",
            "mentor.feedback.CardCommandNotYetAvailableIntegrationTest",
            "mentor.feedback.CardCommandPostExactIntegrationTest",
            "mentor.feedback.CardCommandReverseIntegrationTest",
            "mentor.feedback.FeedbackHistoryQueryIntegrationTest",
            "mentor.feedback.FeedbackPrivateHistoryIntegrationTest",
            "mentor.feedback.FeedbackReviewControllerIntegrationTest",
            "reviews.groupdetail.PracticeGroupReviewHistoryIntegrationTest",
            "reviews.reviewoutput.ReviewResultListVisibilityIntegrationTest",
            "reviews.trace.ReviewTraceIntegrationTest",
            "reviews.profile.PracticeProfileReviewIntegrationTest",
            "reviews.result.OwnWithdrawnFeedbackIntegrationTest",
            "reviews.review.WorkAcrossWorkspacesIntegrationTest",
            "reviews.review.AbstractResultAdmissionIntegrationTest",
            "reviews.result.ResultHistoryIntegrationTest",
            "reviews.review.RequestedReviewReuseIntegrationTest",
            "reviews.review.ReviewOperationalViewsIntegrationTest",
            "reviews.review.ReviewTimingFactsIntegrationTest",
            "reviews.review.TeamContentCanarySweepIntegrationTest",
            "practices.review.feedbackmode.FeedbackModeReviewIntegrationTest",
            "reviews.scan.ScanReportIntegrationTest",
            "connections.provider.github.installation.GitHubFirstSyncIntegrationTest",
            "workspaces.RepositoryProviderScopeIntegrationTest");

    @Test
    void shouldMatchReviewedContextDeclarationsWhenArchitectureTestsRun() {
        assertInventory(SpringBootTest.class, SPRING_BOOT_TESTS);
        assertInventory(JsonTest.class, JSON_TESTS);
        assertInventory(DataJpaTest.class, DATA_JPA_TESTS);
        assertInventory(TestPropertySource.class, PROPERTY_SOURCE_TESTS);
        assertInventory(DirtiesContext.class, DIRTY_CONTEXT_TESTS);
        Set<String> mockitoBeans = classesWithTests.stream()
                .filter(javaClass -> !isOwnFixture(javaClass))
                .filter(javaClass -> javaClass.isAnnotatedWith(MockitoBean.class)
                        || javaClass.isAnnotatedWith(MockitoBeans.class)
                        || javaClass.getFields().stream()
                                .anyMatch(field -> field.isAnnotatedWith(MockitoBean.class)
                                        || field.isAnnotatedWith(MockitoBeans.class)))
                .map(JavaClass::getName)
                .collect(Collectors.toCollection(TreeSet::new));
        assertThat(mockitoBeans)
                .as("@MockitoBean changes Spring's context-cache key; reuse an existing"
                        + " configuration or review this inventory")
                .isEqualTo(MOCKITO_BEAN_TESTS);

        Set<String> dynamicProperties = classesWithTests.stream()
                .flatMap(javaClass -> javaClass.getMethods().stream())
                .filter(method -> method.isAnnotatedWith(DynamicPropertySource.class))
                .map(method -> method.getOwner().getName())
                .collect(Collectors.toCollection(TreeSet::new));
        assertThat(dynamicProperties)
                .as("@DynamicPropertySource changes Spring's context-cache key; reuse a" + " reviewed test base")
                .isEqualTo(DYNAMIC_PROPERTY_TESTS);
    }

    @Test
    void shouldKeepTheReviewedFullApplicationContextBudgetWhenArchitectureTestsRun() {
        Set<JavaClass> fullContextTests = classesWithTests.stream()
                .filter(this::usesFullApplicationContext)
                .collect(Collectors.toSet());
        Set<String> configurationBearingTests = fullContextTests.stream()
                .filter(this::hasDirectContextCustomizer)
                .map(JavaClass::getName)
                .collect(Collectors.toCollection(TreeSet::new));

        assertThat(configurationBearingTests)
                .as("Every full-context configuration variant must be assigned to a reviewed" + " merged key")
                .isEqualTo(FULL_CONTEXT_ASSIGNMENTS.keySet());

        Set<String> mergedKeys =
                fullContextTests.stream().map(this::mergedContextKey).collect(Collectors.toCollection(TreeSet::new));
        assertThat(FULL_CONTEXT_JUSTIFICATIONS.keySet()).isEqualTo(mergedKeys);
        assertThat(FULL_CONTEXT_JUSTIFICATIONS.values())
                .allSatisfy(reason -> assertThat(reason).isNotBlank());

        Map<String, Map<String, Set<String>>> declarationsByKey = fullContextTests.stream()
                .filter(javaClass -> !javaClass.getModifiers().contains(JavaModifier.ABSTRACT))
                .collect(Collectors.groupingBy(
                        this::mergedContextKey,
                        TreeMap::new,
                        Collectors.groupingBy(
                                this::contextDeclarations,
                                TreeMap::new,
                                Collectors.mapping(JavaClass::getSimpleName, Collectors.toCollection(TreeSet::new)))));
        assertThat(declarationsByKey)
                .as("Classes that share a reviewed key must declare the same context configuration; Spring"
                        + " starts one context per distinct declaration")
                .allSatisfy((key, declarations) -> assertThat(declarations).hasSize(1));
    }

    @Test
    void shouldRejectLegacyMockBeansWhenArchitectureTestsRun() {
        Set<String> declarations = classesWithTests.stream()
                .filter(javaClass -> hasAnnotationNamed(javaClass.getAnnotations(), "MockBean", "MockBeans")
                        || javaClass.getFields().stream()
                                .anyMatch(field -> hasAnnotationNamed(field.getAnnotations(), "MockBean", "MockBeans")))
                .map(JavaClass::getName)
                .collect(Collectors.toCollection(TreeSet::new));
        assertThat(declarations)
                .as("Use Spring Framework @MockitoBean; legacy @MockBean is forbidden")
                .isEmpty();
    }

    @Test
    void shouldDetectImplicitContextCustomizersWhenArchitectureTestsRun() {
        assertThat(hasDirectContextCustomizer(classesWithTests.get(NestedConfigurationFixture.class)))
                .isTrue();
        assertThat(hasDirectContextCustomizer(classesWithTests.get(TestBeanFixture.class)))
                .isTrue();
    }

    @Test
    void shouldTellContextDeclarationsApartWhenArchitectureTestsRun() {
        assertThat(contextDeclarations(classesWithTests.get(PropertyFixture.class)))
                .isEqualTo(contextDeclarations(classesWithTests.get(SamePropertyFixture.class)))
                .isNotEqualTo(contextDeclarations(classesWithTests.get(OtherPropertyFixture.class)));
        assertThat(contextDeclarations(classesWithTests.get(RunnableMockFixture.class)))
                .isNotEqualTo(contextDeclarations(classesWithTests.get(SupplierMockFixture.class)));
        assertThat(contextDeclarations(classesWithTests.get(ShortClientTimeoutFixture.class)))
                .isNotEqualTo(contextDeclarations(classesWithTests.get(LongClientTimeoutFixture.class)));
        assertThat(contextDeclarations(classesWithTests.get(NestedConfigurationFixture.class)))
                .isNotEqualTo(contextDeclarations(classesWithTests.get(TestBeanFixture.class)));
    }

    private boolean hasAnnotationNamed(Set<? extends JavaAnnotation<?>> annotations, String... names) {
        Set<String> expectedNames = Set.of(names);
        return annotations.stream()
                .anyMatch(annotation ->
                        expectedNames.contains(annotation.getRawType().getSimpleName()));
    }

    private void assertInventory(Class<? extends Annotation> annotation, Set<String> expected) {
        Set<String> actual = classesWithTests.stream()
                .filter(javaClass -> !isOwnFixture(javaClass) && javaClass.isAnnotatedWith(annotation))
                .map(JavaClass::getName)
                .collect(Collectors.toCollection(TreeSet::new));
        assertThat(actual)
                .as(
                        "@%s changes Spring's context-cache key; reuse an existing configuration or"
                                + " review this inventory",
                        annotation.getSimpleName())
                .isEqualTo(expected);
    }

    private boolean usesFullApplicationContext(JavaClass javaClass) {
        return (javaClass.isAnnotatedWith(SpringBootTest.class)
                || javaClass.getAllRawSuperclasses().stream()
                        .anyMatch(superclass -> superclass.getName().equals(name("testconfig.BaseIntegrationTest"))
                                || superclass.getName().equals(name("testconfig.RealAuthIntegrationTest"))));
    }

    private boolean hasDirectContextCustomizer(JavaClass javaClass) {
        return (javaClass.getAnnotations().stream().anyMatch(this::isContextAnnotation)
                || javaClass.getFields().stream()
                        .anyMatch(field -> field.getAnnotations().stream().anyMatch(this::isBeanOverride))
                || javaClass.getMethods().stream()
                        .anyMatch(method -> method.isAnnotatedWith(DynamicPropertySource.class))
                || classesWithTests.stream()
                        .filter(candidate -> isNestedInside(candidate, javaClass))
                        .anyMatch(candidate -> candidate.isAnnotatedWith(TestConfiguration.class)));
    }

    private boolean isContextAnnotation(JavaAnnotation<?> annotation) {
        return CONTEXT_ANNOTATIONS.contains(annotation.getRawType().getSimpleName())
                || CONTEXT_META_ANNOTATIONS.stream()
                        .anyMatch(meta -> annotation.getRawType().isMetaAnnotatedWith(meta));
    }

    private boolean isBeanOverride(JavaAnnotation<?> annotation) {
        return annotation.getRawType().isMetaAnnotatedWith(BeanOverride.class);
    }

    /** The fixtures nested in this class prove the rules; they are not tests in the inventories. */
    private boolean isOwnFixture(JavaClass javaClass) {
        return isNestedInside(javaClass, classesWithTests.get(SpringTestContextArchitectureTest.class));
    }

    private boolean isNestedInside(JavaClass candidate, JavaClass owner) {
        JavaClass current = candidate;
        while (current.getEnclosingClass().isPresent()) {
            current = current.getEnclosingClass().orElseThrow();
            if (current.equals(owner)) return true;
        }
        return false;
    }

    /** The context-cache inputs that a test class and its superclasses declare. */
    private String contextDeclarations(JavaClass javaClass) {
        return Stream.concat(Stream.of(javaClass), javaClass.getAllRawSuperclasses().stream())
                .flatMap(owner -> Stream.of(
                                owner.getAnnotations().stream()
                                        .filter(this::isContextAnnotation)
                                        .map(this::describe),
                                owner.getFields().stream()
                                        .flatMap(field -> field.getAnnotations().stream()
                                                .filter(this::isBeanOverride)
                                                .map(annotation -> describe(annotation) + " "
                                                        + field.getRawType().getName())),
                                owner.getMethods().stream()
                                        .filter(method -> method.isAnnotatedWith(DynamicPropertySource.class))
                                        .map(method -> "@DynamicPropertySource " + method.getFullName()),
                                classesWithTests.stream()
                                        .filter(nested -> isNestedInside(nested, owner)
                                                && nested.isAnnotatedWith(TestConfiguration.class))
                                        .map(nested -> "@TestConfiguration " + nested.getName()))
                        .flatMap(declarations -> declarations))
                .sorted()
                .collect(Collectors.joining("\n"));
    }

    private String describe(JavaAnnotation<?> annotation) {
        return "@" + annotation.getRawType().getName()
                + new TreeMap<>(annotation.getProperties())
                        .entrySet().stream()
                                .map(property -> property.getKey() + "="
                                        + Arrays.deepToString(new Object[] {property.getValue()}))
                                .collect(Collectors.joining(", ", "(", ")"));
    }

    private String mergedContextKey(JavaClass javaClass) {
        String assigned = FULL_CONTEXT_ASSIGNMENTS.get(javaClass.getName());
        if (assigned != null) return assigned;
        // A subclass of a keyed abstract base shares that base's context; `base` and `real-auth` are defaults.
        for (JavaClass superclass : javaClass.getAllRawSuperclasses()) {
            String inherited = FULL_CONTEXT_ASSIGNMENTS.get(superclass.getName());
            if (inherited != null && !inherited.equals("base") && !inherited.equals("real-auth")) return inherited;
        }
        boolean realAuth = javaClass.getAllRawSuperclasses().stream()
                .anyMatch(superclass -> superclass.getName().equals(name("testconfig.RealAuthIntegrationTest")));
        return realAuth ? "real-auth" : "base";
    }

    private static Set<String> names(String... relativeNames) {
        return Arrays.stream(relativeNames)
                .map(name -> "de.tum.cit.aet.hephaestus." + name)
                .collect(Collectors.toUnmodifiableSet());
    }

    private static Map.Entry<String, String> assignment(String relativeName, String key) {
        return Map.entry(name(relativeName), key);
    }

    private static String name(String relativeName) {
        return "de.tum.cit.aet.hephaestus." + relativeName;
    }

    private static final class NestedConfigurationFixture {

        @SuppressWarnings("UnusedNestedClass") // ArchUnit reads it as the nested @TestConfiguration under
        // test
        @TestConfiguration
        static class Configuration {}
    }

    @TestPropertySource(properties = "fixture=1")
    private static final class PropertyFixture {}

    @TestPropertySource(properties = "fixture=1")
    private static final class SamePropertyFixture {}

    @TestPropertySource(properties = "fixture=2")
    private static final class OtherPropertyFixture {}

    private static final class RunnableMockFixture {

        @SuppressWarnings("UnusedVariable") // ArchUnit reads its bean override; Spring never loads the fixture
        @MockitoBean
        @Nullable
        Runnable dependency;
    }

    private static final class SupplierMockFixture {

        @SuppressWarnings("UnusedVariable") // ArchUnit reads its bean override; Spring never loads the fixture
        @MockitoBean
        @Nullable
        Supplier<String> dependency;
    }

    @AutoConfigureWebTestClient(timeout = "1s")
    private static final class ShortClientTimeoutFixture {}

    @AutoConfigureWebTestClient(timeout = "2s")
    private static final class LongClientTimeoutFixture {}

    private static final class TestBeanFixture {

        @SuppressWarnings("UnusedVariable") // ArchUnit reads its @TestBean annotation; Spring never loads the
        // fixture
        @TestBean
        @Nullable
        String dependency;
    }
}
