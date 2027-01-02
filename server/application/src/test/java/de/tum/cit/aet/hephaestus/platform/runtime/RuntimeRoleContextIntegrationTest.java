package de.tum.cit.aet.hephaestus.platform.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.zaxxer.hikari.HikariDataSource;
import de.tum.cit.aet.hephaestus.Application;
import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.account.spi.ResearchParticipationQuery;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.auth.AccountReferenceService;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionStrategies;
import de.tum.cit.aet.hephaestus.context.connections.connection.InstalledAccounts;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventAdmission;
import de.tum.cit.aet.hephaestus.context.connections.integrations.quillroom.QuillroomConnection;
import de.tum.cit.aet.hephaestus.context.entities.items.integrations.quillroom.QuillroomWork;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.IntegrationManifestRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmRepositoryItemLifecycle;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.MonitoredRepositoryQuery;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.lifecycle.GitHubInstallationLifecycle;
import de.tum.cit.aet.hephaestus.context.integrations.slack.access.channel.SlackConsentBlocks;
import de.tum.cit.aet.hephaestus.context.integrations.slack.commands.interactivity.SlackInteractivityHandler;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackConfig;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.connection.SlackBotTokenRevocationService;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.consent.SlackParticipantConsent;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.consent.SlackParticipantConsentRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.privacy.retention.SlackDataEraser;
import de.tum.cit.aet.hephaestus.context.integrations.slack.privacy.retention.SlackPurgeContributor;
import de.tum.cit.aet.hephaestus.context.integrations.slack.privacy.retention.SlackRetentionPurger;
import de.tum.cit.aet.hephaestus.context.integrations.slack.sync.webhooks.ingress.SlackEventsApiSignatureVerifier;
import de.tum.cit.aet.hephaestus.context.sync.inbox.ProviderEventHandlerResolver;
import de.tum.cit.aet.hephaestus.context.sync.inbox.ProviderEventReceiver;
import de.tum.cit.aet.hephaestus.context.sync.webhook.WebhookPayloadSizeFilter;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership;
import de.tum.cit.aet.hephaestus.organizations.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.AccountWorkspaces;
import de.tum.cit.aet.hephaestus.platform.audit.spi.AuditLog;
import de.tum.cit.aet.hephaestus.platform.audit.spi.ElevatedAccess;
import de.tum.cit.aet.hephaestus.platform.security.SystemSecrets;
import de.tum.cit.aet.hephaestus.reviews.requests.spi.ReviewStart;
import de.tum.cit.aet.hephaestus.reviews.runs.PracticeReviewCoverageService;
import de.tum.cit.aet.hephaestus.reviews.runs.adapter.EvidenceDeliveryAuthorization;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckMarkService;
import de.tum.cit.aet.hephaestus.reviews.runs.context.CitedSourceAccess;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.servlet.Filter;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import javax.sql.DataSource;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.boot.convert.ApplicationConversionService;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.assertj.AssertableWebApplicationContext;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.BootstrapUtils;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.support.TransactionTemplate;

/** Refreshes the complete application graph without running image pulls or opening worker sessions. */
@Tag("integration")
@ContextConfiguration(classes = Application.class)
class RuntimeRoleContextIntegrationTest {

    @Test
    void shouldResolveEveryApplicationBean() {
        var database = PostgreSQLTestContainer.createApplicationDatabase("runtime_role_server");
        int maximum = 16;
        var configuration =
                BootstrapUtils.resolveTestContextBootstrapper(getClass()).buildMergedContextConfiguration();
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
                        "hephaestus.integration.slack.enabled=true",
                        "hephaestus.integration.outline.enabled=true",
                        RuntimeRole.SERVER_PROPERTY + "=true");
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
                    assertThat(manifest.reviewContribution().observes()).containsExactly(QuillroomWork.DOCUMENT);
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
            assertThat(application.getBeansWithAnnotation(WorkspaceScopedController.class))
                    .isNotEmpty();
            assertThat(application).hasSingleBean(AuditLog.class);
            assertThat(application).hasSingleBean(ElevatedAccess.class);
            assertThat(application).hasSingleBean(AccountReferenceService.class);
            assertThat(application).hasSingleBean(ResearchParticipationQuery.class);
            assertThat(application).hasSingleBean(MonitoredRepositoryQuery.class);
            assertThat(application).hasSingleBean(PracticeReviewCoverageService.class);
            assertThat(application).hasSingleBean(GitHubInstallationLifecycle.class);
            assertThat(application).hasSingleBean(InstalledAccounts.class);
            assertThat(application).hasSingleBean(AccountWorkspaces.class);
            assertThat(application).hasSingleBean(SlackRetentionPurger.class);
            assertThat(application).hasSingleBean(SlackDataEraser.class);
            assertThat(application).hasSingleBean(SlackPurgeContributor.class);
            assertThat(application).hasSingleBean(ProviderEventReceiver.class);
            assertThat(application).hasSingleBean(CheckMarkService.class);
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
                "artifact_expiry",
                "auth_event_retention",
                "board_result_cleanup",
                "captured_work_expiry",
                "connection_erasure",
                "export_generation",
                "export_retention",
                "llm_usage_retention",
                "saved_case_retention",
                "slack_message_retention");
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

    /**
     * While the server holds its entire configured pool, the pool's connections are all live and it has no other session. Only client sessions count: an autovacuum worker on the database is not
     * the server's.
     */
    private static void assertDatabaseConnections(
            AssertableWebApplicationContext application, PostgreSQLTestContainer.TestDatabase database, int maximum)
            throws SQLException {
        var borrowed = new ArrayList<Connection>();
        try {
            var pool = application.getBean("dataSource", DataSource.class).unwrap(HikariDataSource.class);
            assertThat(pool.getMaximumPoolSize()).isEqualTo(maximum);
            assertThat(pool.getMinimumIdle()).isEqualTo(2);
            var pooled = new HashSet<Integer>();
            for (int i = 0; i < maximum; i++) {
                var connection = pool.getConnection();
                borrowed.add(connection);
                pooled.add(backendPid(connection));
            }
            assertThat(pooled).hasSize(maximum);
            var sessions = new HashSet<Integer>();
            try (var observer =
                            DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                    var statement = observer.createStatement();
                    var check =
                            statement.executeQuery("SELECT pid FROM pg_stat_activity WHERE datname=current_database()"
                                    + " AND backend_type='client backend' AND pid<>pg_backend_pid()")) {
                while (check.next()) {
                    sessions.add(check.getInt(1));
                }
            }
            assertThat(sessions).containsAll(pooled);
            sessions.removeAll(pooled);
            assertThat(sessions).as("sessions outside the pool").isEmpty();
        } finally {
            for (var connection : borrowed) {
                connection.close();
            }
        }
    }

    private static int backendPid(Connection connection) throws SQLException {
        try (var statement = connection.createStatement();
                var check = statement.executeQuery("SELECT pg_backend_pid()")) {
            assertThat(check.next()).isTrue();
            return check.getInt(1);
        }
    }

    /**
     * The server receives Slack Events and publishes them, and answers interactivity, committing a button's consent
     * change before it answers Slack.
     */
    private static void assertSlackIngress(AssertableWebApplicationContext application) throws Exception {
        assertThat(application).hasSingleBean(MessageTeams.class);
        assertThat(application.getBeansOfType(EventAdmission.class).values())
                .allSatisfy(admission -> assertThat(admission.tool()).isEqualTo("slack"))
                .extracting(EventAdmission::onlyEvent)
                .containsExactlyInAnyOrder(
                        null,
                        "block_actions",
                        "reaction_added",
                        "reaction_removed",
                        "file_shared",
                        "file_unshared",
                        "file_deleted",
                        "file_change",
                        "user_change");
        assertThat(application).hasSingleBean(SlackBotTokenRevocationService.class);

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
        String secret = "test-key";
        // WebApplicationContextRunner does not run the startup code that registers the first host.
        application.getBean("organizationDirectory", ApplicationRunner.class).run(new DefaultApplicationArguments());
        var fixtures =
                new FixtureSql(application.getBean(JdbcTemplate.class), application.getBean(TransactionTemplate.class));
        // This context owns a separate database. Use its transaction for the app and leave the request unbound.
        var app = fixtures.read(jdbc -> {
            var workspace = application
                    .getBean(WorkspaceRepository.class)
                    .saveAndFlush(WorkspaceTestFixtures.activeWorkspace("role-slack-ingress"));
            var registered = WorkFixtures.slackApp(workspace.getId());
            registered.signWith(application.getBean(SystemSecrets.class), secret);
            return registered;
        });
        String interactivity = app.path() + "/interactivity";
        List<Filter> guards = Arrays.stream(application.getBeanNamesForType(FilterRegistrationBean.class))
                .<FilterRegistrationBean<?>>map(name -> (FilterRegistrationBean<?>) application.getBean(name))
                .filter(registration -> registration.getUrlPatterns().contains(interactivity)
                        || registration.getUrlPatterns().contains("/webhooks/*"))
                .sorted(Comparator.comparingInt(registration -> registration.getOrder()))
                .map(registration -> Objects.requireNonNull(registration.getFilter()))
                .toList();
        assertThat(guards).<Class<?>>extracting(Object::getClass).containsExactly(WebhookPayloadSizeFilter.class);
        var builder = MockMvcBuilders.webAppContextSetup(application);
        guards.forEach(filter -> builder.addFilter(filter, "/webhooks/*"));
        MockMvc mvc = builder.addFilter(application.getBean("organizationFilter", Filter.class))
                .addFilter(application.getBean("springSecurityFilterChain", Filter.class))
                .build();

        byte[] body = ("payload="
                        + URLEncoder.encode(
                                "{\"api_app_id\":\"" + app.nativeId()
                                        + "\",\"type\":\"block_actions\",\"team\":{\"id\":\"T0ROLECONTEXT\"},"
                                        + "\"user\":{\"id\":\"U0ROLECONTEXT\"},\"actions\":[]}",
                                StandardCharsets.UTF_8))
                .getBytes(StandardCharsets.UTF_8);
        String timestamp = Long.toString(Instant.now().getEpochSecond());

        mvc.perform(post(interactivity)
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .header("X-Slack-Request-Timestamp", timestamp)
                        .header("X-Slack-Signature", slackSignature(secret, timestamp, body))
                        .content(body))
                .andExpect(status().isOk());
        mvc.perform(post(interactivity)
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .header("X-Slack-Request-Timestamp", timestamp)
                        .header("X-Slack-Signature", slackSignature("not-the-signing-secret", timestamp, body))
                        .content(body))
                .andExpect(status().isUnauthorized());
        // Without a Content-Length the payload bound refuses the body before anything buffers it.
        mvc.perform(post(interactivity)
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .header(HttpHeaders.TRANSFER_ENCODING, "chunked"))
                .andExpect(status().isLengthRequired());

        assertSignedConsentCommitsBeforeAcknowledgement(application, mvc, secret, fixtures);
    }

    private static void assertSignedConsentCommitsBeforeAcknowledgement(
            AssertableWebApplicationContext application, MockMvc mvc, String secret, FixtureSql fixtures)
            throws Exception {
        var workspaces = fixtures.asCaller(application.getBean(WorkspaceRepository.class));
        Workspace workspace = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("role-slack-consent"));
        Workspace sibling = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("role-slack-sibling"));
        String team = "TROLECONSENT";
        String actor = "UROLEACTOR";
        String otherMember = "UROLEOTHER";
        var app = fixtures.read(jdbc -> {
            var connection = ConnectionFixtures.slack(workspace.getId(), new SlackConfig(team, null, null));
            var registered = WorkFixtures.slackApp(workspace.getId());
            registered.signWith(application.getBean(SystemSecrets.class), secret);
            ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
            application.getBean(ConnectionRepository.class).saveAndFlush(connection);
            return registered;
        });
        String interactivity = app.path() + "/interactivity";
        fixtures.first().bind().run(() -> {
            linkSlackMember(application, workspace, team, actor);
            linkSlackMember(application, workspace, team, otherMember);
        });

        var consents = fixtures.asCaller(application.getBean(SlackParticipantConsentRepository.class));
        var actorKey = new SlackParticipantConsent.Id(workspace.getId(), team, actor);
        var otherKey = new SlackParticipantConsent.Id(workspace.getId(), team, otherMember);
        var siblingKey = new SlackParticipantConsent.Id(sibling.getId(), team, actor);
        assertThat(consents.findById(actorKey)).isEmpty();
        assertThat(consents.findById(otherKey)).isEmpty();
        assertThat(consents.findById(siblingKey)).isEmpty();

        // A button value cannot redirect a person's consent decision to another member. A blank channel
        // keeps the real handler's optional outbound confirmation off this HTTP/commit proof.
        String payload =
                "{\"api_app_id\":\"" + app.nativeId() + "\",\"type\":\"block_actions\",\"team\":{\"id\":\"" + team
                        + "\"},\"user\":{\"id\":\"" + actor + "\"},\"actions\":[{\"action_id\":\""
                        + SlackConsentBlocks.ACTION_PARTICIPANT_OPT_OUT + "\",\"value\":\"" + otherMember + "\"}]}";
        byte[] body =
                ("payload=" + URLEncoder.encode(payload, StandardCharsets.UTF_8)).getBytes(StandardCharsets.UTF_8);
        String timestamp = Long.toString(Instant.now().getEpochSecond());
        mvc.perform(post(interactivity)
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .header("X-Slack-Request-Timestamp", timestamp)
                        .header("X-Slack-Signature", slackSignature("not-the-signing-secret", timestamp, body))
                        .content(body))
                .andExpect(status().isUnauthorized());
        assertThat(consents.findById(actorKey)).isEmpty();
        assertThat(consents.findById(otherKey)).isEmpty();

        mvc.perform(post(interactivity)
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
        identity.setServerId(Objects.requireNonNull(provider.getId()));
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
