package de.tum.cit.aet.hephaestus.platform.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.zaxxer.hikari.HikariDataSource;
import de.tum.cit.aet.hephaestus.Application;
import de.tum.cit.aet.hephaestus.accounts.auditlog.AuditLog;
import de.tum.cit.aet.hephaestus.accounts.auth.AccountReferenceService;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.ResearchParticipationQuery;
import de.tum.cit.aet.hephaestus.accounts.contract.ElevatedAccess;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.agentruns.attempt.AttemptTokenIssuer;
import de.tum.cit.aet.hephaestus.agentruns.attempt.AttemptTokenVerifier;
import de.tum.cit.aet.hephaestus.agentruns.gateway.GatewayLimits;
import de.tum.cit.aet.hephaestus.agentruns.gateway.SandboxDispatcher;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunReaper;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.ReviewSandboxDefaults;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionStrategies;
import de.tum.cit.aet.hephaestus.connections.connection.InstalledAccounts;
import de.tum.cit.aet.hephaestus.connections.contract.EventAdmission;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventHandlerResolver;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventReceiver;
import de.tum.cit.aet.hephaestus.connections.integrations.github.installation.GitHubInstallationReconciler;
import de.tum.cit.aet.hephaestus.connections.integrations.quillroom.QuillroomConnection;
import de.tum.cit.aet.hephaestus.connections.integrations.slack.SlackConfig;
import de.tum.cit.aet.hephaestus.connections.integrations.slack.connection.SlackBotTokenRevocationService;
import de.tum.cit.aet.hephaestus.connections.integrations.slack.webhook.SlackEventsApiSignatureVerifier;
import de.tum.cit.aet.hephaestus.connections.integrations.slack.webhook.SlackSignatureVerifier;
import de.tum.cit.aet.hephaestus.connections.webhook.WebhookPayloadSizeFilter;
import de.tum.cit.aet.hephaestus.mentor.integrations.slack.channel.SlackConsentBlocks;
import de.tum.cit.aet.hephaestus.mentor.integrations.slack.domain.SlackParticipantConsent;
import de.tum.cit.aet.hephaestus.mentor.integrations.slack.domain.SlackParticipantConsentRepository;
import de.tum.cit.aet.hephaestus.mentor.integrations.slack.interactivity.SlackInteractivityHandler;
import de.tum.cit.aet.hephaestus.mentor.integrations.slack.retention.SlackDataEraser;
import de.tum.cit.aet.hephaestus.mentor.integrations.slack.retention.SlackPurgeContributor;
import de.tum.cit.aet.hephaestus.mentor.integrations.slack.retention.SlackRetentionPurger;
import de.tum.cit.aet.hephaestus.platform.web.ApiPath;
import de.tum.cit.aet.hephaestus.reviews.adapter.EvidenceDeliveryAuthorization;
import de.tum.cit.aet.hephaestus.reviews.context.CitedSourceAccess;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobCompletionService;
import de.tum.cit.aet.hephaestus.reviews.result.ResultAdmissionPolicy;
import de.tum.cit.aet.hephaestus.reviews.result.ResultMarkService;
import de.tum.cit.aet.hephaestus.reviews.review.PracticeReviewCoverageService;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStart;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.docs.item.DocumentEvents;
import de.tum.cit.aet.hephaestus.work.integrations.github.lifecycle.GitHubInstallationLifecycle;
import de.tum.cit.aet.hephaestus.work.integrations.quillroom.QuillroomWork;
import de.tum.cit.aet.hephaestus.work.registry.IntegrationManifestRegistry;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmRepositoryItemLifecycle;
import de.tum.cit.aet.hephaestus.work.spi.MonitoredRepositoryQuery;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.workspaces.spi.AccountWorkspaces;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.servlet.Filter;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.boot.convert.ApplicationConversionService;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.assertj.AssertableWebApplicationContext;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.BootstrapUtils;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.util.ClassUtils;

/** Refreshes the complete application graph without running image pulls or opening worker sessions. */
@Tag("integration")
@ContextConfiguration(classes = Application.class)
class RuntimeRoleContextIntegrationTest {
    private static final String SLACK_INTERACTIVITY = "/webhooks/slack/interactivity";

    /** The processes a release runs: the server, with or without agent jobs. */
    enum Deployment {
        SERVER(false),
        SERVER_WITH_AGENTS(true);

        final boolean agents;

        Deployment(boolean agents) {
            this.agents = agents;
        }
    }

    @ParameterizedTest
    @EnumSource(Deployment.class)
    void shouldResolveEveryApplicationBeanForEachDeployment(Deployment process) {
        boolean agents = process.agents;
        var database = PostgreSQLTestContainer.createApplicationDatabase(
                "runtime_role_" + process.name().toLowerCase(Locale.ROOT));
        int maximum = 16;
        var configuration = BootstrapUtils.resolveTestContextBootstrapper(
                        agents ? AgentRuntimeWithoutCluster.class : getClass())
                .buildMergedContextConfiguration();
        var runner = new WebApplicationContextRunner()
                .withInitializer(application -> {
                    var conversion = new ApplicationConversionService();
                    application.getEnvironment().setConversionService(conversion);
                    application.getBeanFactory().setConversionService(conversion);
                })
                .withInitializer(new ConfigDataApplicationContextInitializer())
                .withInitializer(application -> application
                        .getEnvironment()
                        .getPropertySources()
                        .addFirst(new SystemEnvironmentPropertySource(
                                "chart-role-pool",
                                Map.of(
                                        "SPRING_DATASOURCE_HIKARI_MAXIMUM_POOL_SIZE",
                                        Integer.toString(maximum),
                                        "SPRING_DATASOURCE_HIKARI_MINIMUM_IDLE",
                                        "2"))))
                .withInitializer(application -> configuration
                        .getContextCustomizers()
                        .forEach(customizer -> customizer.customizeContext(application, configuration)))
                .withUserConfiguration(Application.class)
                .withPropertyValues(
                        "spring.profiles.active=default",
                        "spring.config.import=classpath:application-test.yml",
                        "spring.main.allow-bean-definition-overriding=false",
                        "spring.main.lazy-initialization=false",
                        "spring.liquibase.enabled=false",
                        "spring.datasource.url=" + database.jdbcUrl(),
                        "spring.datasource.username=" + database.username(),
                        "spring.datasource.password=" + database.password(),
                        "hephaestus.agent.enabled=" + agents,
                        "hephaestus.integration.slack.enabled=true",
                        "hephaestus.integration.outline.enabled=true",
                        RuntimeRole.SERVER_PROPERTY + "=true");
        if (agents) {
            // Resolve the real agent runtime graph; this test has no cluster and starts no sandbox.
            runner = runner.withPropertyValues("hephaestus.sandbox.kubernetes.namespace=role-test-sandboxes");
        }
        var key = IntegrationKind.fromName("QUILLROOM");
        var document = "quillroom.document";
        runner.withUserConfiguration(QuillroomConnection.class, QuillroomWork.class)
                .run(application -> {
                    assertThat(application).hasNotFailed();
                    assertThat(application
                                    .getBean(ConnectionStrategies.class)
                                    .require(key)
                                    .kind())
                            .isEqualTo(QuillroomWork.KIND)
                            .isNotSameAs(QuillroomWork.KIND);
                    var manifest = application
                            .getBean(IntegrationManifestRegistry.class)
                            .manifestFor(key)
                            .orElseThrow();
                    assertThat(manifest.reviewContribution().observes()).containsExactly(DocumentEvents.DOCUMENT);
                    assertThat(application
                                    .getBean(ProviderEventHandlerResolver.class)
                                    .dispatch(document))
                            .isPresent();
                });
        runner.run(application -> {
            assertThat(application).hasNotFailed();
            assertThat(application.getBean(ConnectionStrategies.class).find(key))
                    .isEmpty();
            assertThat(application.getBean(IntegrationManifestRegistry.class).manifestFor(key))
                    .isEmpty();
            assertThat(application.getBean(ProviderEventHandlerResolver.class).dispatch(document))
                    .isEmpty();
            assertThat(RuntimeRole.enabled(application.getEnvironment())).containsExactly(RuntimeRole.SERVER);
            assertPrivacyJobsStartAtZero(application.getBean(MeterRegistry.class));
            assertThat(application).hasSingleBean(ScmRepositoryItemLifecycle.class);
            assertThat(application).hasSingleBean(AgentRunReaper.class);
            assertThat(application).hasSingleBean(ReviewJobCompletionService.class);
            assertThat(application.getBeansWithAnnotation(WorkspaceScopedController.class))
                    .isNotEmpty();
            assertThat(application).hasSingleBean(AuditLog.class);
            assertThat(application).hasSingleBean(ElevatedAccess.class);
            assertThat(application).hasSingleBean(AccountReferenceService.class);
            assertThat(application).hasSingleBean(ResearchParticipationQuery.class);
            assertThat(application).hasSingleBean(MonitoredRepositoryQuery.class);
            assertThat(application).hasSingleBean(PracticeReviewCoverageService.class);
            assertThat(application).hasSingleBean(ResultAdmissionPolicy.class);
            assertThat(application).hasSingleBean(GitHubInstallationLifecycle.class);
            assertThat(application).hasSingleBean(InstalledAccounts.class);
            assertThat(application).hasSingleBean(GitHubInstallationReconciler.class);
            assertThat(application).hasSingleBean(AccountWorkspaces.class);
            assertThat(application).hasSingleBean(SlackRetentionPurger.class);
            assertThat(application).hasSingleBean(SlackDataEraser.class);
            assertThat(application).hasSingleBean(SlackPurgeContributor.class);
            // Reviews and AI Models read these in every role, also where no gateway or sandbox runs.
            assertThat(application).hasSingleBean(GatewayLimits.class);
            assertThat(application).hasSingleBean(ReviewSandboxDefaults.class);
            // The name of the health component that the operator's documentation shows.
            assertThat(application).hasBean("practiceReviewHealthIndicator");
            if (agents) {
                assertThat(application).hasSingleBean(ResultAdmissionPolicy.class);
                assertThat(application).hasSingleBean(SandboxDispatcher.class);
                assertSandboxTokenCannotActAsAPerson(application);
            } else {
                assertThat(application).doesNotHaveBean(SandboxDispatcher.class);
            }
            assertThat(application).hasSingleBean(ProviderEventReceiver.class);
            assertThat(application).hasSingleBean(ResultMarkService.class);
            assertThat(application).hasSingleBean(CitedSourceAccess.class);
            assertThat(application).hasSingleBean(EvidenceDeliveryAuthorization.class);
            // A claim replaces a queued review through the review's own start service, with the real ledger.
            assertThat(application).hasSingleBean(ReviewStart.class);
            assertDatabaseConnections(application, database, maximum);
            assertSlackIngress(application);
        });
    }

    /** The alert needs a series even for a job that never runs. */
    private static void assertPrivacyJobsStartAtZero(MeterRegistry meters) {
        var jobs = List.of(
                "account_erasure",
                "auth_event_retention",
                "board_result_cleanup",
                "captured_work_expiry",
                "connection_erasure",
                "conversation_copy_retention",
                "conversation_retention",
                "export_generation",
                "export_retention",
                "llm_usage_retention",
                "saved_case_retention");
        for (String outcome : List.of("success", "incomplete", "failure")) {
            var counters =
                    meters.find("privacy.job.completed").tag("outcome", outcome).counters();
            assertThat(counters)
                    .as("privacy jobs with outcome %s", outcome)
                    .extracting(counter -> counter.getId().getTag("job"))
                    .containsExactlyInAnyOrderElementsOf(jobs);
            assertThat(counters)
                    .allSatisfy(counter -> assertThat(counter.count()).isZero());
        }
    }

    /** The same server must recognize its sandbox credential and refuse it on both application routes. */
    private static void assertSandboxTokenCannotActAsAPerson(AssertableWebApplicationContext application)
            throws Exception {
        UUID sandbox = UUID.randomUUID();
        String token = application
                .getBean(AttemptTokenIssuer.class)
                .issueForSandbox(
                        sandbox,
                        1,
                        "conversation:" + UUID.randomUUID(),
                        Instant.now().plusSeconds(600));
        assertThat(application
                        .getBean(AttemptTokenVerifier.class)
                        .verifySandbox(token)
                        .sandboxId())
                .isEqualTo(sandbox);

        MockMvc mvc = MockMvcBuilders.webAppContextSetup(application)
                .addFilter(application.getBean("springSecurityFilterChain", Filter.class))
                .build();
        String bearer = "Bearer " + token;
        mvc.perform(get(ApiPath.of("/user")).header(HttpHeaders.AUTHORIZATION, bearer))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, containsString("invalid_token")));
        mvc.perform(post(
                                ApiPath.of("/workspaces/example/practices/reviews/feedback/{feedbackId}/retry"),
                                UUID.randomUUID())
                        .header(HttpHeaders.AUTHORIZATION, bearer))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, containsString("invalid_token")));
    }

    /**
     * The components that keep one dedicated connection outside Hikari to {@code LISTEN}. Each opens it on first use, so
     * how many are connected at a given moment depends on timing.
     */
    private static final List<String> LISTENERS = List.of(
            "de.tum.cit.aet.hephaestus.mentor.conversation.ConversationLedgerNotifications",
            "de.tum.cit.aet.hephaestus.reviews.context.EvidenceErasureNotifications",
            "de.tum.cit.aet.hephaestus.aimodels.proxy.LlmPoolNotifications",
            "de.tum.cit.aet.hephaestus.agentruns.run.AgentRunNotifications");

    /**
     * While the server holds its entire configured pool, the pool's connections are all live and every other session
     * of the server is one of its listeners. Only client sessions count: an autovacuum worker on the database is not
     * the server's.
     */
    private static void assertDatabaseConnections(
            AssertableWebApplicationContext application, PostgreSQLTestContainer.TestDatabase database, int maximum)
            throws SQLException, ClassNotFoundException {
        var borrowed = new ArrayList<java.sql.Connection>();
        try {
            var pool = application.getBean(HikariDataSource.class);
            assertThat(pool.getMaximumPoolSize()).isEqualTo(maximum);
            assertThat(pool.getMinimumIdle()).isEqualTo(2);
            var pooled = new HashSet<Integer>();
            for (int i = 0; i < maximum; i++) {
                var connection = pool.getConnection();
                borrowed.add(connection);
                pooled.add(backendPid(connection));
            }
            assertThat(pooled).hasSize(maximum);
            int listeners = 0;
            for (String type : LISTENERS) {
                listeners += application.getBeanNamesForType(
                                ClassUtils.forName(type, RuntimeRoleContextIntegrationTest.class.getClassLoader()))
                        .length;
            }
            var sessions = new HashSet<Integer>();
            try (var observer =
                            DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                    var statement = observer.createStatement();
                    var result =
                            statement.executeQuery("SELECT pid FROM pg_stat_activity WHERE datname=current_database()"
                                    + " AND backend_type='client backend' AND pid<>pg_backend_pid()")) {
                while (result.next()) {
                    sessions.add(result.getInt(1));
                }
            }
            assertThat(sessions).containsAll(pooled);
            sessions.removeAll(pooled);
            assertThat(sessions).as("sessions outside the pool").hasSizeLessThanOrEqualTo(listeners);
        } finally {
            for (var connection : borrowed) {
                connection.close();
            }
        }
    }

    private static int backendPid(java.sql.Connection connection) throws SQLException {
        try (var statement = connection.createStatement();
                var result = statement.executeQuery("SELECT pg_backend_pid()")) {
            assertThat(result.next()).isTrue();
            return result.getInt(1);
        }
    }

    /**
     * The server receives Slack Events and publishes them, and answers interactivity, committing a button's consent
     * change before it answers Slack.
     */
    private static void assertSlackIngress(AssertableWebApplicationContext application) throws Exception {
        assertThat(application).hasSingleBean(MessageTeams.class);
        assertThat(application.getBeansOfType(EventAdmission.class))
                .as("one admission for the messages, one for the clicks")
                .hasSize(2);
        assertThat(application).hasSingleBean(SlackBotTokenRevocationService.class);
        assertThat(application).hasSingleBean(SlackSignatureVerifier.class);
        assertThat(application).hasSingleBean(SlackEventsApiSignatureVerifier.class);
        assertThat(application).hasSingleBean(SlackInteractivityHandler.class);
        assertSignedInteractivityIsAnswered(application);
    }

    /**
     * A button press through what the server registers for the path, in the servlet order: the payload
     * bound, the security chain, then the signature check of the receiver and the real handler. The press names a team
     * no workspace is connected to, so the receiver looks it up in the migrated database, finds nobody and answers 200.
     */
    private static void assertSignedInteractivityIsAnswered(AssertableWebApplicationContext application)
            throws Exception {
        List<Filter> guards = Arrays.stream(application.getBeanNamesForType(FilterRegistrationBean.class))
                .<FilterRegistrationBean<?>>map(name -> (FilterRegistrationBean<?>) application.getBean(name))
                .filter(registration -> registration.getUrlPatterns().contains(SLACK_INTERACTIVITY)
                        || registration.getUrlPatterns().contains("/webhooks/*"))
                .sorted(Comparator.comparingInt(registration -> registration.getOrder()))
                .map(registration -> Objects.requireNonNull(registration.getFilter()))
                .toList();
        assertThat(guards).<Class<?>>extracting(Object::getClass).containsExactly(WebhookPayloadSizeFilter.class);
        var builder = MockMvcBuilders.webAppContextSetup(application);
        guards.forEach(filter -> builder.addFilter(filter, SLACK_INTERACTIVITY));
        MockMvc mvc = builder.addFilter(application.getBean("springSecurityFilterChain", Filter.class))
                .build();

        String secret = application.getEnvironment().getRequiredProperty("hephaestus.integration.slack.signing-secret");
        byte[] body = ("payload="
                        + URLEncoder.encode(
                                "{\"type\":\"block_actions\",\"team\":{\"id\":\"T0ROLECONTEXT\"},"
                                        + "\"user\":{\"id\":\"U0ROLECONTEXT\"},\"actions\":[]}",
                                StandardCharsets.UTF_8))
                .getBytes(StandardCharsets.UTF_8);
        String timestamp = Long.toString(Instant.now().getEpochSecond());

        mvc.perform(post(SLACK_INTERACTIVITY)
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .header("X-Slack-Request-Timestamp", timestamp)
                        .header("X-Slack-Signature", slackSignature(secret, timestamp, body))
                        .content(body))
                .andExpect(status().isOk());
        mvc.perform(post(SLACK_INTERACTIVITY)
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .header("X-Slack-Request-Timestamp", timestamp)
                        .header("X-Slack-Signature", slackSignature("not-the-signing-secret", timestamp, body))
                        .content(body))
                .andExpect(status().isUnauthorized());
        // Without a Content-Length the payload bound refuses the body before anything buffers it.
        mvc.perform(post(SLACK_INTERACTIVITY)
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .header(HttpHeaders.TRANSFER_ENCODING, "chunked"))
                .andExpect(status().isLengthRequired());

        assertSignedConsentCommitsBeforeAcknowledgement(application, mvc, secret);
    }

    private static void assertSignedConsentCommitsBeforeAcknowledgement(
            AssertableWebApplicationContext application, MockMvc mvc, String secret) throws Exception {
        var workspaces = application.getBean(WorkspaceRepository.class);
        Workspace workspace = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("role-slack-consent"));
        Workspace sibling = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("role-slack-sibling"));
        String team = "TROLECONSENT";
        String actor = "UROLEACTOR";
        String otherMember = "UROLEOTHER";
        var connection = new Connection(workspace.getId(), IntegrationKind.SLACK, new SlackConfig(team, null, null));
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        application.getBean(ConnectionRepository.class).saveAndFlush(connection);
        linkSlackMember(application, workspace, team, actor);
        linkSlackMember(application, workspace, team, otherMember);

        var consents = application.getBean(SlackParticipantConsentRepository.class);
        var actorKey = new SlackParticipantConsent.Id(workspace.getId(), team, actor);
        var otherKey = new SlackParticipantConsent.Id(workspace.getId(), team, otherMember);
        var siblingKey = new SlackParticipantConsent.Id(sibling.getId(), team, actor);
        assertThat(consents.findById(actorKey)).isEmpty();
        assertThat(consents.findById(otherKey)).isEmpty();
        assertThat(consents.findById(siblingKey)).isEmpty();

        // A button value cannot redirect a person's consent decision to another member. A blank channel
        // keeps the real handler's optional outbound confirmation off this HTTP/commit proof.
        String payload = "{\"type\":\"block_actions\",\"team\":{\"id\":\"" + team
                + "\"},\"user\":{\"id\":\"" + actor + "\"},\"actions\":[{\"action_id\":\""
                + SlackConsentBlocks.ACTION_PARTICIPANT_OPT_OUT + "\",\"value\":\"" + otherMember + "\"}]}";
        byte[] body =
                ("payload=" + URLEncoder.encode(payload, StandardCharsets.UTF_8)).getBytes(StandardCharsets.UTF_8);
        String timestamp = Long.toString(Instant.now().getEpochSecond());
        mvc.perform(post(SLACK_INTERACTIVITY)
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .header("X-Slack-Request-Timestamp", timestamp)
                        .header("X-Slack-Signature", slackSignature("not-the-signing-secret", timestamp, body))
                        .content(body))
                .andExpect(status().isUnauthorized());
        assertThat(consents.findById(actorKey)).isEmpty();
        assertThat(consents.findById(otherKey)).isEmpty();

        mvc.perform(post(SLACK_INTERACTIVITY)
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .header("X-Slack-Request-Timestamp", timestamp)
                        .header("X-Slack-Signature", slackSignature(secret, timestamp, body))
                        .content(body))
                .andExpect(status().isOk());
        // No outer test transaction or polling: this read follows the completed HTTP acknowledgement.
        SlackParticipantConsent recorded = consents.findById(actorKey).orElseThrow();
        assertThat(recorded.isIngestionOptedOut()).isTrue();
        assertThat(consents.findById(otherKey)).isEmpty();
        assertThat(consents.findById(siblingKey)).isEmpty();
    }

    private static void linkSlackMember(
            AssertableWebApplicationContext application, Workspace workspace, String team, String slackUserId) {
        var accounts = application.getBean(AccountRepository.class);
        var account = accounts.saveAndFlush(new Account("role-consent-" + slackUserId));
        long accountId = Objects.requireNonNull(account.getId());
        application
                .getBean(MembershipService.class)
                .createMembership(workspace, accountId, Membership.WorkspaceRole.MEMBER);
        var provider = application
                .getBean(IdentityProviderRepository.class)
                .findByTypeAndServerUrl(IdentityProviderType.SLACK, "https://slack.com")
                .orElseThrow();
        var identity = new Identity();
        identity.setAccount(account);
        identity.setProviderId(Objects.requireNonNull(provider.getId()));
        identity.setProviderTeamId(team);
        identity.setProviderUserKey(slackUserId);
        application.getBean(IdentityRepository.class).saveAndFlush(identity);
    }

    private static String slackSignature(String secret, String timestamp, byte[] body) throws GeneralSecurityException {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        mac.update(("v0:" + timestamp + ":").getBytes(StandardCharsets.UTF_8));
        return "v0=" + HexFormat.of().formatHex(mac.doFinal(body));
    }
}
