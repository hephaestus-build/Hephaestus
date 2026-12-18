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
            assignment("core.evaluation.EvaluationDisabledIntegrationTest", "evaluation-disabled"),
            assignment("core.evaluation.EvaluationIntegrationTest", "evaluation-enabled"),
            assignment("agent.job.ReviewJobEventListenerIntegrationTest", "review-enqueue-atomicity"),
            assignment("workspace.RepositoryProviderScopeIntegrationTest", "repository-provider-scope"),
            assignment("workspace.ManualRepositoryAuthorityIntegrationTest", "manual-repository-authority"),
            assignment("workspace.WorkspaceRepositoryCoverageIntegrationTest", "repository-coverage"),
            assignment("workspace.GitLabWorkspaceCreationIntegrationTest", "gitlab-workspace-creation"),
            assignment("workspace.WorkspacePurgeIntegrationTest", "gitlab-workspace-creation"),
            assignment("StartupBudgetIntegrationTest", "startup"),
            assignment("AgentRuntimeOffIntegrationTest", "agent-off-e2e"),
            assignment("practices.feedback.FeedbackRecipientRowSecurityIntegrationTest", "recipient-row-security"),
            assignment("core.privacy.PersonDataRecoveryStartupIntegrationTest", "erasure-recovery"),
            assignment("account.PersonalGoalIntegrationTest", "personal-goal-export-race"),
            assignment("core.privacy.PersonOutlineCopiesIntegrationTest", "outline-enabled"),
            assignment("core.privacy.LeftoverOutlineErasureIntegrationTest", "outline-enabled"),
            assignment("conversation.OutlineSourceErasureIntegrationTest", "outline-enabled"),
            assignment("conversation.TeamQuestionIntegrationTest", "team-question-answers"),
            assignment("mentor.runtime.TeamQuestionAnswerIntegrationTest", "team-question-answer-turn"),
            assignment("core.privacy.PrivacyJournalOutageIntegrationTest", "privacy-journal-bucket"),
            assignment("core.privacy.PrivacyJournalReplyIntegrationTest", "privacy-journal-bucket"),
            assignment(
                    "core.privacy.PrivacyJournalConfiguredBucketIntegrationTest", "privacy-journal-configured-bucket"),
            assignment("core.privacy.S3PrivacyJournalStoreIntegrationTest", "privacy-journal-bucket"),
            assignment("practices.weeklydigest.WeeklyDigestIntegrationTest", "review-evidence-freshness"),
            assignment("agent.practice.live.PracticeScriptLiveLlmTest", "practice-script-live"),
            assignment("practices.review.ReviewEndToEndIntegrationTest", "review-end-to-end"),
            assignment("practices.review.ScanEndToEndFixtures", "scan-end-to-end"),
            assignment("core.auth.clientsession.ClientSessionConcurrencyIntegrationTest", "dev-login"),
            assignment("core.auth.clientsession.ClientSessionIntegrationTest", "dev-login"),
            assignment("core.auth.consent.ConsentSignInBootstrapIntegrationTest", "consent-sign-in"),
            assignment("core.auth.dev.DevLoginIntegrationTest", "dev-login"),
            assignment("core.auth.oauth.OidcSignInIntegrationTest", "oidc-test-issuer"),
            assignment("core.auth.mcp.McpAuthorizationConformanceIntegrationTest", "dev-login"),
            assignment("project.HostClientSessionIntegrationTest", "dev-login"),
            assignment("project.HostPairingIntegrationTest", "dev-login"),
            assignment("project.HostReviewControllerIntegrationTest", "dev-login"),
            assignment("project.HostPairingRateLimitIntegrationTest", "host-pairing-rate-limits"),
            assignment("project.HostSessionRotationIntegrationTest", "dev-login"),
            assignment("project.HostSubmissionControllerIntegrationTest", "dev-login"),
            assignment("project.HostSubmissionRateLimitIntegrationTest", "host-submission-rate-limits"),
            assignment("core.auth.mcp.McpPasskeyConsentIntegrationTest", "required-passkeys"),
            assignment("core.auth.mcp.McpTokenRestRefusalIntegrationTest", "mcp-audience-overlap"),
            assignment("practices.mcp.McpInsightToolsIntegrationTest", "dev-login"),
            assignment("practices.mcp.McpPracticeToolsIntegrationTest", "dev-login"),
            assignment("practices.mcp.McpWriteToolsIntegrationTest", "dev-login"),
            assignment("project.mcp.McpTeamProjectToolIntegrationTest", "dev-login"),
            assignment("core.auth.webauthn.PasskeyLifecycleIntegrationTest", "required-passkeys"),
            assignment("core.auth.webauthn.TestInstanceAssuranceIntegrationTest", "test-instance-assurance"),
            assignment("integration.core.consumer.ProviderEventContentionIntegrationTest", "outline-enabled"),
            assignment("integration.core.oauth.SlackOAuthCallbackConflictIntegrationTest", "slack-signed"),
            assignment("integration.core.sync.api.SyncControllerIntegrationTest", "sync-controller-focused"),
            assignment("practices.repository.PracticeRepositorySyncIntegrationTest", "practice-repository-checkout"),
            assignment("integration.outline.OutlineFrameworkRegistrationIntegrationTest", "outline-enabled"),
            assignment(
                    "integration.outline.collection.OutlineCollectionAdminControllerIntegrationTest",
                    "outline-enabled"),
            assignment(
                    "integration.outline.connect.OutlineConnectionAdminControllerIntegrationTest", "outline-enabled"),
            assignment("integration.outline.item.DocumentItemSourceIntegrationTest", "outline-origin"),
            assignment("agent.conversation.host.TurnContextOutlineSourceIntegrationTest", "outline-origin"),
            assignment("integration.outline.sync.OutlineDocumentSyncIntegrationTest", "outline-enabled"),
            assignment("integration.outline.sync.OutlineAuthorshipErasureIntegrationTest", "outline-enabled"),
            assignment("integration.scm.domain.item.ScmItemSourceIntegrationTest", "scm-source-currentness"),
            assignment("integration.scm.github.BaseGitHubLiveIntegrationTest", "github-live"),
            assignment(
                    "integration.scm.github.installation.GitHubUninstallProviderRemovalIntegrationTest",
                    "outline-enabled"),
            assignment(
                    "integration.scm.github.installation.adoption.GitHubInstallationAdoptionIntegrationTest",
                    "github-installation-adoption"),
            assignment(
                    "integration.scm.gitlab.credentials.GitLabTokenLifecycleIntegrationTest", "gitlab-token-lifecycle"),
            assignment(
                    "integration.scm.gitlab.webhook.GitLabWebhookIngressIntegrationTest",
                    "provider-event-receiver-spy"),
            assignment(
                    "integration.scm.gitlab.workspace.GitLabWorkspaceEventRoutingIntegrationTest",
                    "gitlab-event-routing"),
            assignment(
                    "integration.scm.workspace.gitlab.GitLabStoppedProjectServiceIntegrationTest",
                    "gitlab-stopped-project"),
            assignment("integration.slack.SlackConsentLifecycleE2EIntegrationTest", "slack-lifecycle"),
            assignment("integration.slack.channel.SlackChannelAdminControllerIntegrationTest", "slack-signed"),
            assignment("integration.slack.connect.SlackScopesControllerIntegrationTest", "slack-signed"),
            assignment("integration.slack.item.SlackThreadProjectionIntegrationTest", "slack-ingest"),
            assignment("integration.slack.item.ThreadItemSourceIntegrationTest", "slack-enabled"),
            assignment("integration.slack.preferences.SlackPersonalContextGrantIntegrationTest", "slack-signed"),
            assignment(
                    "integration.slack.preferences.SlackUserPreferencesAfterDisconnectIntegrationTest", "slack-signed"),
            assignment("agent.conversation.host.SlackTurnReadsNoAppEntryIntegrationTest", "slack-signed"),
            assignment("agent.conversation.host.SlackTurnDocumentsIntegrationTest", "slack-signed"),
            assignment("integration.slack.webhook.SlackMentorIngressIntegrationTest", "slack-signed"),
            assignment("notification.AccountSecurityEmailIntegrationTest", "email-capture"),
            assignment("notification.RoleChangeEmailIntegrationTest", "email-capture"),
            assignment("notification.email.EmailAdminControllerIntegrationTest", "email-capture"),
            assignment("notification.NotificationPublicationFairnessIntegrationTest", "registry-fairness"),
            assignment("practices.acrossworkspace.PracticesAcrossWorkspaceIntegrationTest", "review-standing"),
            assignment("practices.feedback.AbstractFeedbackIntegrationTest", "feedback-source-facts"),
            assignment("practices.feedback.AbstractFeedbackDeliveryIntegrationTest", "review-feedbackdelivery"),
            assignment("agent.adapter.EvidenceDeliveryAuthorizationIntegrationTest", "review-delivery-authorization"),
            assignment("practices.feedback.FeedbackGateIntegrationTest", "review-feedbackgate"),
            assignment("agent.handler.PublicReviewEligibilityIntegrationTest", "review-feedbackgate"),
            assignment("practices.feedback.FeedbackPreparationReceiptIntegrationTest", "review-preparation-receipt"),
            assignment("practices.feedback.TeamReviewJobPathsIntegrationTest", "review-preparation-receipt"),
            assignment("practices.feedback.CardOfReplacedFeedbackIntegrationTest", "review-preparation-receipt"),
            assignment("practices.feedback.CardCommandNotYetAvailableIntegrationTest", "review-preparation-receipt"),
            assignment("practices.feedback.CardCommandPostExactIntegrationTest", "review-preparation-receipt"),
            assignment("practices.feedback.CardCommandReverseIntegrationTest", "review-preparation-receipt"),
            assignment("practices.feedback.CardReadStatesIntegrationTest", "feedback-card-evidence"),
            assignment("practices.feedback.FeedbackHistoryQueryIntegrationTest", "review-feedbackhistoryquery"),
            assignment("practices.feedback.FeedbackPrivateHistoryIntegrationTest", "review-privatehistory"),
            assignment("practices.feedback.FeedbackReviewControllerIntegrationTest", "review-feedbackreviewcontroller"),
            assignment("practices.groupdetail.PracticeGroupReviewHistoryIntegrationTest", "review-evidence"),
            assignment("practices.reviewoutput.ReviewResultListVisibilityIntegrationTest", "review-evidence"),
            assignment("practices.profile.PracticeProfileReviewIntegrationTest", "review-evidence"),
            assignment("practices.research.ResearchDisclosureControllerIntegrationTest", "research-disclosure-http"),
            assignment("practices.review.AbstractResultAdmissionIntegrationTest", "review-resultadmission"),
            assignment("practices.result.OwnWithdrawnFeedbackIntegrationTest", "review-evidence"),
            assignment("practices.review.WorkAcrossWorkspacesIntegrationTest", "review-evidence"),
            assignment("practices.result.MigratedHistoryReadIntegrationTest", "review-migrated-history"),
            assignment("practices.profile.PracticeProfileReadCostIntegrationTest", "review-migrated-history-freshness"),
            assignment("practices.profile.PracticeProfileOverviewIntegrationTest", "review-migrated-history"),
            assignment("practices.review.PracticeTrialControllerIntegrationTest", "review-migrated-history"),
            assignment("practices.result.ResultHistoryIntegrationTest", "review-resulthistory"),
            assignment("practices.review.DisabledIntegrationHistoryIntegrationTest", "review-disabled-integrations"),
            assignment("practices.review.RequestedReviewReuseIntegrationTest", "requested-source-reuse"),
            assignment("practices.review.ReviewOperationalViewsIntegrationTest", "review-reviewoperationalviews"),
            assignment("practices.review.ReviewTimingFactsIntegrationTest", "review-reviewtimingfacts"),
            assignment("practices.review.feedbackmode.FeedbackModeReviewIntegrationTest", "review-feedbackmodereview"),
            assignment("practices.scan.ScanReportIntegrationTest", "review-scanreport"),
            assignment("practices.review.TeamContentCanarySweepIntegrationTest", "review-content-canary-sweep"),
            assignment("practices.review.ReviewContentStateIntegrationTest", "review-detail-version-race"),
            assignment("practices.review.PracticeTrialTeamBoardIntegrationTest", "trial-report-read-race"),
            assignment("observability.ScrapeContractIntegrationTest", "scrape-contract"),
            assignment("performance.SignedInApiReadCostIntegrationTest", "signed-in-read-cost"),
            assignment("productfeedback.ProductFeedbackEmailIntegrationTest", "email-capture"),
            assignment("productfeedback.ProductFeedbackUpdateEmailIntegrationTest", "email-capture"),
            assignment("productfeedback.AbstractProductFeedbackFilingIntegrationTest", "product-feedback-github"),
            assignment(
                    "productfeedback.PrivateDestinationOutOfWorkspacesIntegrationTest",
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
                    "scan-end-to-end",
                    "real scan request, pin, driver, Git capture, gateway, proxy, admission and report with only the"
                            + " sandbox container, the model provider, and the repository's remote and credential"
                            + " stubbed"),
            Map.entry("base", "shared PostgreSQL, HTTP, security, review fixtures and application acceptance context"),
            Map.entry(
                    "gitlab-workspace-creation",
                    "real workspace creation and purge, persisted group identity and endpoint validation with only the provider group confirmation controlled"),
            Map.entry(
                    "erasure-recovery",
                    "real recovery profile, manifest binding and lifecycle ordering before scheduler and consumer startup"),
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
                    "trial-report-read-race",
                    "real trial reads with person-data suppression and the review report query spied to change the"
                            + " report, an AI choice or the team AI rule between the read's steps, current SCM source"
                            + " access controlled, and the team source check spied to refuse a board"),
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
                    "github-installation-adoption",
                    "the default admin-only workspace creation policy, with the GitHub App's own installation read stubbed"),
            Map.entry("outline-origin", "enabled Outline integration wiring with one allowed document origin"),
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
                    "real persisted historical reads and trial routes with only current SCM source access controlled"),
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
            "core.evaluation.EvaluationIntegrationTest",
            "StartupBudgetIntegrationTest",
            "AgentRuntimeOffIntegrationTest",
            "practices.feedback.FeedbackRecipientRowSecurityIntegrationTest",
            "testconfig.BaseIntegrationTest",
            "testconfig.RealAuthIntegrationTest");

    private static final Set<String> JSON_TESTS = names(
            "integration.MultiVersionFixtureTest",
            "integration.outline.client.OutlineApiFixtureDeserializationTest",
            "integration.outline.client.OutlineDeserializationToleranceTest");

    private static final Set<String> DATA_JPA_TESTS = names(
            "core.auth.clientsession.ClientSessionMigratedSchemaTest",
            "integration.schema.ProductionSchemaContractIntegrationTest");

    private static final Set<String> DYNAMIC_PROPERTY_TESTS = names(
            "core.privacy.PrivacyJournalConfiguredBucketIntegrationTest",
            "core.evaluation.EvaluationDisabledIntegrationTest",
            "core.evaluation.EvaluationIntegrationTest",
            "StartupBudgetIntegrationTest",
            "AgentRuntimeOffIntegrationTest",
            "practices.feedback.FeedbackRecipientRowSecurityIntegrationTest",
            "practices.review.ReviewEndToEndIntegrationTest",
            "practices.review.ScanEndToEndFixtures",
            "core.privacy.PersonDataRecoveryStartupIntegrationTest",
            "agent.practice.live.PracticeScriptLiveLlmTest",
            "core.auth.clientsession.ClientSessionMigratedSchemaTest",
            "integration.schema.ProductionSchemaContractIntegrationTest",
            "integration.scm.gitlab.workspace.GitLabWorkspaceEventRoutingIntegrationTest",
            "practices.feedback.FeedbackPrivateHistoryIntegrationTest",
            "testconfig.BaseIntegrationTest",
            "testconfig.RealAuthIntegrationTest");

    private static final Set<String> PROPERTY_SOURCE_TESTS = names(
            "integration.scm.github.installation.adoption.GitHubInstallationAdoptionIntegrationTest",
            "core.auth.webauthn.TestInstanceAssuranceIntegrationTest",
            "core.auth.webauthn.PasskeyLifecycleIntegrationTest",
            "core.auth.clientsession.ClientSessionConcurrencyIntegrationTest",
            "core.auth.clientsession.ClientSessionIntegrationTest",
            "core.auth.consent.ConsentSignInBootstrapIntegrationTest",
            "core.auth.dev.DevLoginIntegrationTest",
            "core.auth.oauth.OidcSignInIntegrationTest",
            "core.auth.mcp.McpAuthorizationConformanceIntegrationTest",
            "core.auth.mcp.McpPasskeyConsentIntegrationTest",
            "core.auth.mcp.McpTokenRestRefusalIntegrationTest",
            "project.HostClientSessionIntegrationTest",
            "project.HostPairingIntegrationTest",
            "project.HostPairingRateLimitIntegrationTest",
            "project.HostSessionRotationIntegrationTest",
            "project.HostReviewControllerIntegrationTest",
            "project.HostSubmissionControllerIntegrationTest",
            "project.HostSubmissionRateLimitIntegrationTest",
            "core.privacy.PersonOutlineCopiesIntegrationTest",
            "core.privacy.LeftoverOutlineErasureIntegrationTest",
            "conversation.OutlineSourceErasureIntegrationTest",
            "practices.mcp.McpInsightToolsIntegrationTest",
            "practices.mcp.McpPracticeToolsIntegrationTest",
            "practices.mcp.McpWriteToolsIntegrationTest",
            "project.mcp.McpTeamProjectToolIntegrationTest",
            "integration.core.consumer.ProviderEventContentionIntegrationTest",
            "integration.core.oauth.SlackOAuthCallbackConflictIntegrationTest",
            "integration.outline.OutlineFrameworkRegistrationIntegrationTest",
            "integration.outline.collection.OutlineCollectionAdminControllerIntegrationTest",
            "integration.outline.connect.OutlineConnectionAdminControllerIntegrationTest",
            "integration.outline.item.DocumentItemSourceIntegrationTest",
            "agent.conversation.host.TurnContextOutlineSourceIntegrationTest",
            "integration.outline.sync.OutlineDocumentSyncIntegrationTest",
            "integration.outline.sync.OutlineAuthorshipErasureIntegrationTest",
            "integration.scm.github.installation.GitHubUninstallProviderRemovalIntegrationTest",
            "integration.slack.SlackConsentLifecycleE2EIntegrationTest",
            "integration.slack.channel.SlackChannelAdminControllerIntegrationTest",
            "integration.slack.connect.SlackScopesControllerIntegrationTest",
            "integration.slack.item.SlackThreadProjectionIntegrationTest",
            "integration.slack.item.ThreadItemSourceIntegrationTest",
            "integration.slack.preferences.SlackPersonalContextGrantIntegrationTest",
            "integration.slack.preferences.SlackUserPreferencesAfterDisconnectIntegrationTest",
            "agent.conversation.host.SlackTurnReadsNoAppEntryIntegrationTest",
            "agent.conversation.host.SlackTurnDocumentsIntegrationTest",
            "integration.slack.webhook.SlackMentorIngressIntegrationTest",
            "notification.AccountSecurityEmailIntegrationTest",
            "notification.RoleChangeEmailIntegrationTest",
            "notification.email.EmailAdminControllerIntegrationTest",
            "observability.ScrapeContractIntegrationTest",
            "performance.SignedInApiReadCostIntegrationTest",
            "practices.research.ResearchDisclosureControllerIntegrationTest",
            "practices.review.DisabledIntegrationHistoryIntegrationTest",
            "practices.review.ScmEventReviewIntegrationTest$QuietWindow",
            "productfeedback.ProductFeedbackEmailIntegrationTest",
            "productfeedback.ProductFeedbackUpdateEmailIntegrationTest",
            "productfeedback.AbstractProductFeedbackFilingIntegrationTest",
            "productfeedback.PrivateDestinationOutOfWorkspacesIntegrationTest",
            "testconfig.BaseIntegrationTest",
            "testconfig.RealAuthIntegrationTest");

    // Its context runs the worker's poller, which would claim the review jobs of later classes in an unsharded run.
    private static final Set<String> DIRTY_CONTEXT_TESTS = names(
            // Its journal bucket closes with the class, so no later class may reuse its context.
            "core.privacy.PrivacyJournalConfiguredBucketIntegrationTest",
            "core.evaluation.EvaluationDisabledIntegrationTest",
            "core.evaluation.EvaluationIntegrationTest",
            "practices.review.ReviewEndToEndIntegrationTest",
            "practices.review.ScanEndToEndFixtures");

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
            "core.privacy.PrivacyJournalOutageIntegrationTest",
            "core.privacy.PrivacyJournalReplyIntegrationTest",
            "core.privacy.S3PrivacyJournalStoreIntegrationTest",
            "practices.feedback.FeedbackRecipientRowSecurityIntegrationTest",
            "practices.repository.PracticeRepositorySyncIntegrationTest",
            "integration.scm.github.installation.adoption.GitHubInstallationAdoptionIntegrationTest",
            "observability.ScrapeContractIntegrationTest",
            "productfeedback.AbstractProductFeedbackFilingIntegrationTest",
            "productfeedback.PrivateDestinationOutOfWorkspacesIntegrationTest",
            "agent.job.ReviewJobEventListenerIntegrationTest",
            "agent.practice.live.PracticeScriptLiveLlmTest",
            "practices.review.ReviewEndToEndIntegrationTest",
            "practices.review.ScanEndToEndFixtures",
            "core.runtime.AgentRuntimeWithoutCluster",
            "workspace.ManualRepositoryAuthorityIntegrationTest",
            "workspace.WorkspaceRepositoryCoverageIntegrationTest",
            "agent.adapter.EvidenceDeliveryAuthorizationIntegrationTest",
            "practices.weeklydigest.WeeklyDigestIntegrationTest",
            "agent.handler.PublicReviewEligibilityIntegrationTest",
            "practices.result.MigratedHistoryReadIntegrationTest",
            "practices.profile.PracticeProfileReadCostIntegrationTest",
            "practices.profile.PracticeProfileOverviewIntegrationTest",
            "integration.scm.gitlab.credentials.GitLabTokenLifecycleIntegrationTest",
            "integration.scm.gitlab.workspace.GitLabWorkspaceEventRoutingIntegrationTest",
            "integration.scm.workspace.gitlab.GitLabStoppedProjectServiceIntegrationTest",
            "integration.slack.SlackConsentLifecycleE2EIntegrationTest",
            "integration.slack.item.ThreadItemSourceIntegrationTest",
            "practices.acrossworkspace.PracticesAcrossWorkspaceIntegrationTest",
            "practices.feedback.AbstractFeedbackDeliveryIntegrationTest",
            "practices.feedback.FeedbackGateIntegrationTest",
            "practices.feedback.FeedbackPreparationReceiptIntegrationTest",
            "practices.feedback.TeamReviewJobPathsIntegrationTest",
            "practices.feedback.CardOfReplacedFeedbackIntegrationTest",
            "practices.feedback.CardCommandNotYetAvailableIntegrationTest",
            "practices.feedback.CardCommandPostExactIntegrationTest",
            "practices.feedback.CardCommandReverseIntegrationTest",
            "practices.feedback.FeedbackHistoryQueryIntegrationTest",
            "practices.feedback.FeedbackPrivateHistoryIntegrationTest",
            "practices.feedback.FeedbackReviewControllerIntegrationTest",
            "practices.groupdetail.PracticeGroupReviewHistoryIntegrationTest",
            "practices.reviewoutput.ReviewResultListVisibilityIntegrationTest",
            "practices.profile.PracticeProfileReviewIntegrationTest",
            "practices.result.OwnWithdrawnFeedbackIntegrationTest",
            "practices.review.WorkAcrossWorkspacesIntegrationTest",
            "practices.review.AbstractResultAdmissionIntegrationTest",
            "practices.result.ResultHistoryIntegrationTest",
            "practices.review.RequestedReviewReuseIntegrationTest",
            "practices.review.ReviewOperationalViewsIntegrationTest",
            "practices.review.ReviewTimingFactsIntegrationTest",
            "practices.review.TeamContentCanarySweepIntegrationTest",
            "practices.review.PracticeTrialControllerIntegrationTest",
            "practices.review.PracticeTrialTeamBoardIntegrationTest",
            "practices.review.feedbackmode.FeedbackModeReviewIntegrationTest",
            "practices.scan.ScanReportIntegrationTest",
            "workspace.RepositoryProviderScopeIntegrationTest");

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
