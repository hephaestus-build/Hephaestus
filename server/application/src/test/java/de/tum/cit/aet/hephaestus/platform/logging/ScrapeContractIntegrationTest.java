package de.tum.cit.aet.hephaestus.platform.logging;

import static org.assertj.core.api.Assertions.assertThat;

import com.zaxxer.hikari.HikariDataSource;
import de.tum.cit.aet.hephaestus.accounts.auth.AccountReferenceService;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.ResearchParticipationQuery;
import de.tum.cit.aet.hephaestus.agentruns.attempt.AttemptTokenIssuer;
import de.tum.cit.aet.hephaestus.agentruns.attempt.AttemptTokenVerifier;
import de.tum.cit.aet.hephaestus.agentruns.gateway.GatewayLimits;
import de.tum.cit.aet.hephaestus.agentruns.gateway.SandboxDispatcher;
import de.tum.cit.aet.hephaestus.agentruns.metrics.AgentMetrics;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunReaper;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.ReviewSandboxDefaults;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventAdmission;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventReceiver;
import de.tum.cit.aet.hephaestus.connections.provider.github.installation.GitHubInstallationReconciler;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackConnections;
import de.tum.cit.aet.hephaestus.connections.provider.slack.connection.SlackBotTokenRevocationService;
import de.tum.cit.aet.hephaestus.connections.provider.slack.webhook.SlackEventsApiSignatureVerifier;
import de.tum.cit.aet.hephaestus.connections.provider.slack.webhook.SlackSignatureVerifier;
import de.tum.cit.aet.hephaestus.mentor.slack.interactivity.SlackInteractivityHandler;
import de.tum.cit.aet.hephaestus.mentor.slack.retention.SlackDataEraser;
import de.tum.cit.aet.hephaestus.mentor.slack.retention.SlackPurgeContributor;
import de.tum.cit.aet.hephaestus.mentor.slack.retention.SlackRetentionPurger;
import de.tum.cit.aet.hephaestus.platform.backup.BackupSchedules;
import de.tum.cit.aet.hephaestus.platform.persistence.MigratedSchemaWait;
import de.tum.cit.aet.hephaestus.platform.runtime.RuntimeRole;
import de.tum.cit.aet.hephaestus.platform.web.ApiPath;
import de.tum.cit.aet.hephaestus.reviews.adapter.EvidenceDeliveryAuthorization;
import de.tum.cit.aet.hephaestus.reviews.context.CitedSourceAccess;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobCompletionService;
import de.tum.cit.aet.hephaestus.reviews.result.ResultAdmissionPolicy;
import de.tum.cit.aet.hephaestus.reviews.result.ResultMarkService;
import de.tum.cit.aet.hephaestus.reviews.review.FixedGatewayPort;
import de.tum.cit.aet.hephaestus.reviews.review.PracticeReviewCoverageService;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStart;
import de.tum.cit.aet.hephaestus.testconfig.ApiWebTestClient;
import de.tum.cit.aet.hephaestus.testconfig.IsolatedTests;
import de.tum.cit.aet.hephaestus.testconfig.OwnApplication;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmRepositoryItemLifecycle;
import de.tum.cit.aet.hephaestus.work.scm.github.lifecycle.GitHubInstallationLifecycle;
import de.tum.cit.aet.hephaestus.work.scm.github.lifecycle.GitHubInstallationProvisioning;
import de.tum.cit.aet.hephaestus.work.scm.github.workspace.GitHubProvisioningAdapter;
import de.tum.cit.aet.hephaestus.work.spi.MonitoredRepositoryQuery;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceScopedController;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.micrometer.prometheusmetrics.PrometheusMeterRegistry;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.springframework.beans.factory.BeanFactoryUtils;
import org.springframework.boot.context.metrics.buffering.BufferingApplicationStartup;
import org.springframework.boot.context.metrics.buffering.StartupTimeline;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.metrics.StartupStep;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.util.ClassUtils;

/**
 * The metric names that the release's alert rules and dashboards read from the roles ({@code job="hephaestus"})
 * exist: in the code, and, for the rules, on the scrape of this context for each meter that a server with agents
 * registers at start. A renamed meter, or a rule or panel that reads a name that no server exports, fails here
 * instead of leaving an alert that never fires or a panel that stays empty.
 *
 * <p>The same start also shows how long each bean takes, that a server with agents resolves each bean without a double
 * of the test applications, which connections to the database it holds, and that nobody signs in without a password. It
 * has no cluster and starts no sandbox. A server without agents starts in {@code
 * PersonDataRecoveryStartupIntegrationTest}.
 */
@Tag("integration")
@ResourceLock(providers = IsolatedTests.class)
class ScrapeContractIntegrationTest {

    /**
     * A server of its own: the shared one also holds the meters of other classes, so its series depend on the class
     * order. It starts as an operator starts it, through the main method. The backup settings are those that the chart
     * gives the server with backups on. The chart renders the rule group hephaestus-backups on the same switch
     * (hephaestus.alertRuleGroups), so this server exports its metric. It has no cluster to read: each read finds no
     * schedule, which the monitor reports as an infinite age.
     *
     * <p>It has the settings of the test profile but not the profile, which leaves out a few beans of the server.
     */
    @SpringBootTest(
            webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
            useMainMethod = SpringBootTest.UseMainMethod.ALWAYS,
            properties = {
                "spring.config.import=classpath:application-test.yml",
                "spring.main.allow-bean-definition-overriding=false",
                "spring.liquibase.enabled=false",
                "hephaestus.agent.enabled=true",
                "hephaestus.sandbox.kubernetes.namespace=scrape-contract-sandboxes",
                "hephaestus.database.backup.namespace=hephaestus",
                "hephaestus.database.backup.cron-jobs=hephaestus-postgresql-backup-full,hephaestus-postgresql-backup-diff",
                "hephaestus.database.backup.coverage=SCHEDULED",
                "hephaestus.features.flags.page-experience-metrics=true",
                "hephaestus.features.flags.browser-fault-reports=true",
                "hephaestus.llm.display-currency=",
                "hephaestus.email.from=noreply@hephaestus.test"
            })
    @ActiveProfiles("default")
    @MockitoBean(types = BackupSchedules.class)
    @MockitoBean(name = "sandboxKubernetesClient", types = KubernetesClient.class, enforceOverride = true)
    abstract static class Server {
        // Migrated before the start, so the migration takes nothing of a bean's time.
        private static final PostgreSQLTestContainer.TestDatabase DATABASE =
                PostgreSQLTestContainer.createApplicationDatabase("scrape_contract");

        @DynamicPropertySource
        static void datasource(DynamicPropertyRegistry registry) {
            registry.add("spring.datasource.url", DATABASE::jdbcUrl);
            registry.add("spring.datasource.username", DATABASE::username);
            registry.add("spring.datasource.password", DATABASE::password);
            registry.add("spring.datasource.hikari.maximum-pool-size", () -> MAXIMUM_CONNECTIONS);
            registry.add("spring.datasource.hikari.minimum-idle", () -> MINIMUM_IDLE);
            // The Kubernetes sandbox runtime needs a fixed gateway port.
            int gateway = FixedGatewayPort.pick();
            registry.add("hephaestus.sandbox.gateway.port", () -> gateway);
            registry.add("hephaestus.agent.sandbox.gateway-url", () -> "http://127.0.0.1:" + gateway);
        }
    }

    private static final int MAXIMUM_CONNECTIONS = 16;
    private static final int MINIMUM_IDLE = 2;

    private static ConfigurableApplicationContext server;
    private static PrometheusMeterRegistry prometheus;

    /** What the server exports before any case asks it for something. */
    private static String scrapeAtStart;

    @BeforeAll
    static void startServer() {
        server = OwnApplication.start(Server.class);
        prometheus = server.getBean(PrometheusMeterRegistry.class);
        scrapeAtStart = prometheus.scrape();
    }

    @AfterAll
    static void closeServer() {
        if (server != null) server.close();
    }

    private static final Path RULES = Path.of("../../deploy/chart/hephaestus/files/hephaestus-alerts.yml");
    private static final Path DASHBOARDS = Path.of("../../deploy/chart/hephaestus/files/dashboards");
    private static final Path SOURCES = Path.of("src/main/java");

    /**
     * Name prefixes of meters that a library registers, not this code: Spring MVC, HikariCP, the JVM and Spring Boot's
     * disk space binder, which reads the file system of the working directory.
     */
    private static final Set<String> LIBRARY = Set.of("http_server_requests", "hikaricp_connections", "jvm_", "disk_");

    /**
     * Rule metrics that this context does not export at start, by the exact name that the rule selects, each with the
     * reason. A new name belongs here only when the meter cannot exist before its first event.
     */
    private static final Map<String, String> ABSENT_AT_START = Map.ofEntries(
            Map.entry(
                    "http_server_requests_seconds_bucket",
                    "a request creates its route's timer; checked after one below"),
            Map.entry("http_server_requests_seconds_count", "a request creates its route's timer"),
            Map.entry("web_vital_duration_seconds_bucket", "a browser report creates it"),
            Map.entry("web_vital_duration_seconds_count", "a browser report creates it"),
            Map.entry("commit_identity_pending", "the commit link correction job registers it when enabled"),
            Map.entry("commit_identity_resolutions_total", "the commit link correction job counts each answer"),
            Map.entry(
                    "evidence_discussion_reads_total",
                    "the first discussion read creates its provider and outcome series"),
            Map.entry("tenancy_violation_total", "a refused statement creates its series"),
            Map.entry("sandbox_gateway_refused_total", "the first refused request creates it, with its reason"),
            Map.entry("attempt_key_sync_failures_total", "the first failure creates it, with its task"),
            Map.entry("agent_review_pool_held", "the first held review creates it, with its pool and reason"),
            Map.entry("llm_pool_limit", "the first model call of a pool creates it"),
            Map.entry("llm_pool_permit_wait_seconds_bucket", "the first model call of a pool creates it"),
            Map.entry("llm_pool_permit_wait_seconds_count", "the first model call of a pool creates it"),
            Map.entry("llm_pool_permits_expired_total", "the first model call of a pool creates it"),
            Map.entry("llm_pool_limit_decreases_total", "the first model call of a pool creates it"),
            Map.entry("llm_pool_first_token_baseline_resets_total", "the first model call of a pool creates it"),
            Map.entry("llm_pool_upstream_absorbed_total", "the first model call of a pool creates it"),
            Map.entry("llm_pool_upstream_throttled_total", "the first model call of a pool creates it"),
            Map.entry("llm_budget_blocked_total", "the first blocked call creates it, with its surface and cap"),
            Map.entry("llm_budget_exhausted_total", "the first exhausted budget creates it, with its cap"),
            Map.entry(
                    "conversation_turn_completed_total",
                    "the first ended turn creates it, with its outcome and detail"),
            Map.entry("event_publications_overdue", "the first overdue publication creates it, with its listener"),
            Map.entry("event_publications_exhausted", "the first exhausted publication creates it, with its listener"),
            Map.entry("integration_inbox_retry_total", "the first retry creates it, with its kind"),
            Map.entry("integration_event_lag_seconds_bucket", "the first event creates it, with its kind"),
            Map.entry("integration_event_lag_seconds_count", "the first event creates it, with its kind"),
            Map.entry("practice_review_refused_total", "the first refused review creates it, with its reason"),
            Map.entry("product_feedback_steps_total", "the first step creates it, with its outcome"),
            Map.entry("webhook_publish_total", "the first delivery creates it, with its provider and outcome"));

    /**
     * The series of a server with agents at start. A meter that registers too many label sets at start grows past it.
     * The agents add the series of the sandboxes, the sandbox gateway, the model proxy and the practice scripts.
     */
    private static final int SERIES_BUDGET = 3100;

    /**
     * Series that the JVM adds with the first collection of each cause. Other tests share the JVM, so which causes it
     * had during the start depends on them.
     */
    private static final Pattern GARBAGE_COLLECTIONS = Pattern.compile("jvm_gc_(pause|concurrent_phase_time)_.*");

    private static final String BEAN_INSTANTIATE = "spring.beans.instantiate";

    // Database connection and schema validation are external to application bean initialization.
    private static final String JPA_WARM_UP_BEAN = "entityManagerFactory";

    private static final Duration PER_BEAN_CEILING = Duration.ofSeconds(6);

    @Test
    void shouldFindEveryRuleAndDashboardMetricInTheCode() throws IOException {
        Set<String> literals;
        try (Stream<Path> files = Files.walk(SOURCES)) {
            var literal = Pattern.compile("\"([a-z][a-z0-9]*(?:[._][a-z0-9]+)+)\"");
            literals = files.filter(file -> file.toString().endsWith(".java"))
                    .flatMap(file -> {
                        try {
                            return literal.matcher(Files.readString(file))
                                    .results()
                                    .map(match -> match.group(1));
                        } catch (IOException e) {
                            throw new IllegalStateException(e);
                        }
                    })
                    .map(name -> name.replace('.', '_'))
                    .collect(Collectors.toSet());
        }
        Set<String> read = new TreeSet<>(ruleMetrics());
        read.addAll(dashboardMetrics());
        Map<String, Set<String>> unknown = new TreeMap<>();
        for (String metric : read) {
            Set<String> families = families(metric);
            if (families.stream()
                    .noneMatch(family ->
                            literals.contains(family) || LIBRARY.stream().anyMatch(family::startsWith))) {
                unknown.put(metric, families);
            }
        }
        assertThat(unknown)
                .as("rule and dashboard metrics without a meter name in the code")
                .isEmpty();
    }

    @Test
    void shouldExportTheInstallationCapForBlockedModelCalls() {
        prometheus
                .counter(AgentMetrics.LLM_BUDGET_BLOCKED, "surface", "model_call", "cap", "installation")
                .increment();
        assertThat(prometheus.scrape())
                .containsPattern(
                        "(?m)^llm_budget_blocked_total[{][^}]*cap=\"installation\"[^}]*surface=\"model_call\"");
    }

    @Test
    void shouldExportEveryRuleMetricThatTheServerRegistersAtStart() throws IOException {
        Set<String> exported = exportedNames(scrapeAtStart);
        Set<String> rules = ruleMetrics();
        Set<String> missing = new TreeSet<>();
        for (String metric : rules) {
            if (!exported.contains(metric) && !ABSENT_AT_START.containsKey(metric)) missing.add(metric);
        }
        assertThat(missing)
                .as("rule metrics that the server does not export at start")
                .isEmpty();
        assertThat(rules)
                .as("every exception still names a metric that a rule reads")
                .containsAll(ABSENT_AT_START.keySet());
    }

    @Test
    void shouldOfferTheBucketsThatTheRulesDivideBy() throws IOException {
        client().get()
                .uri(ApiWebTestClient.root(server, "/livez"))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.status")
                .isEqualTo("UP");
        String scrape = prometheus.scrape();
        Set<String> exported = exportedNames(scrape);

        Map<String, Set<String>> bounds = ruleBucketBounds();
        assertThat(bounds).as("the rules divide by buckets").containsKeys("http_server_requests_seconds_bucket");
        bounds.forEach((family, les) -> {
            // A family that no event created yet has no buckets to check; the export test names why it is absent.
            if (!exported.contains(family) && ABSENT_AT_START.containsKey(family)) return;
            for (String le : les) {
                assertThat(scrape)
                        .as("%s offers le=%s, which a rule reads", family, le)
                        .containsPattern(
                                Pattern.compile("(?m)^" + family + "\\{[^}]*le=\"" + Pattern.quote(le) + "\""));
            }
        });
    }

    /** Counts before any case asks the server for something: each answered route adds a histogram. */
    @Test
    void shouldStayWithinTheSeriesBudgetAtStart() {
        Map<String, Long> seriesOfName = seriesNames(scrapeAtStart)
                .filter(name -> !GARBAGE_COLLECTIONS.matcher(name).matches())
                .collect(Collectors.groupingBy(name -> name, TreeMap::new, Collectors.counting()));
        long series = seriesOfName.values().stream().mapToLong(Long::longValue).sum();
        assertThat(series).as("series at start, by name: %s", seriesOfName).isLessThanOrEqualTo(SERIES_BUDGET);
    }

    /**
     * A bean's step also contains the steps of the beans that it asks for, so each bean counts only for its own time.
     * Other tests run beside this start, and a long chain of beans says little about any one of them.
     */
    @Test
    void shouldKeepBeanInstantiationWithinBudgetWhenApplicationStarts() {
        List<StartupTimeline.TimelineEvent> beans = ((BufferingApplicationStartup) server.getApplicationStartup())
                .getBufferedTimeline().getEvents().stream()
                        .filter(event ->
                                BEAN_INSTANTIATE.equals(event.getStartupStep().getName()))
                        .toList();
        Map<Long, Duration> ofOthers = new HashMap<>();
        for (var bean : beans) {
            Long parent = bean.getStartupStep().getParentId();
            if (parent != null) ofOthers.merge(parent, bean.getDuration(), Duration::plus);
        }
        Map<String, Duration> own = new HashMap<>();
        for (var bean : beans) {
            Duration time = bean.getDuration()
                    .minus(ofOthers.getOrDefault(bean.getStartupStep().getId(), Duration.ZERO));
            own.merge(beanNameOf(bean), time, (a, b) -> a.compareTo(b) >= 0 ? a : b);
        }

        assertThat(own.remove(JPA_WARM_UP_BEAN))
                .as("the %s startup events of beans must contain the exempt bean %s", beans.size(), JPA_WARM_UP_BEAN)
                .isNotNull();
        assertThat(own).as("startup events of other beans").isNotEmpty();
        own.values().removeIf(time -> time.compareTo(PER_BEAN_CEILING) < 0);
        assertThat(own)
                .as("beans that take the budget of %s or longer", PER_BEAN_CEILING)
                .isEmpty();
    }

    /** Each has exactly one bean, whatever condition its configuration has. */
    private static final List<Class<?>> PARTS_OF_A_SERVER_WITH_AGENTS = List.of(
            ScmRepositoryItemLifecycle.class,
            AgentRunReaper.class,
            ReviewJobCompletionService.class,
            AccountReferenceService.class,
            ResearchParticipationQuery.class,
            MonitoredRepositoryQuery.class,
            PracticeReviewCoverageService.class,
            ResultAdmissionPolicy.class,
            GitHubInstallationLifecycle.class,
            GitHubInstallationProvisioning.class,
            GitHubInstallationReconciler.class,
            GitHubProvisioningAdapter.class,
            SlackRetentionPurger.class,
            SlackDataEraser.class,
            SlackPurgeContributor.class,
            GatewayLimits.class,
            ReviewSandboxDefaults.class,
            MigratedSchemaWait.class,
            SandboxDispatcher.class,
            ProviderEventReceiver.class,
            ResultMarkService.class,
            CitedSourceAccess.class,
            EvidenceDeliveryAuthorization.class,
            ReviewStart.class,
            SlackConnections.class,
            SlackBotTokenRevocationService.class,
            SlackSignatureVerifier.class,
            SlackEventsApiSignatureVerifier.class,
            SlackInteractivityHandler.class);

    @Test
    void shouldResolveEveryBeanOfAServerWithAgents() {
        assertThat(RuntimeRole.enabled(server.getEnvironment())).containsExactly(RuntimeRole.SERVER);
        assertThat(PARTS_OF_A_SERVER_WITH_AGENTS)
                .filteredOn(type -> server.getBeanNamesForType(type).length != 1)
                .isEmpty();
        assertThat(server.getBeansWithAnnotation(WorkspaceScopedController.class))
                .isNotEmpty();
        assertThat(server.getBeanNamesForType(ProviderEventAdmission.class))
                .as("one admission for the messages of Slack, one for the clicks")
                .hasSize(2);
        assertThat(server.containsBean("practiceReviewHealthIndicator"))
                .as("the name of the health component that the operator's documentation shows")
                .isTrue();
        assertThat(server.containsBean("databaseRoleGuard"))
                .as("the start refuses a privileged database login")
                .isTrue();
    }

    /** Sign-in without a password is off unless an operator turns it on, also its exemption from the CSRF check. */
    @Test
    void shouldRefuseASignInWithoutAPasswordByDefault() {
        client().post()
                .uri(ApiWebTestClient.root(server, ApiPath.of("/auth/dev-login")))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"username\":\"alice\",\"admin\":true}")
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectCookie()
                .doesNotExist("__Host-HEPHAESTUS_AT")
                .expectBody(Void.class);
        client().get()
                .uri(ApiWebTestClient.root(server, ApiPath.of("/identity-providers")))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$[?(@.registrationId == 'dev')]")
                .doesNotExist();
    }

    /** The server recognizes the credential of its sandbox and refuses it on the routes of a person. */
    @Test
    void shouldRefuseTheTokenOfASandboxAsThatOfAPerson() {
        UUID sandbox = UUID.randomUUID();
        String token = server.getBean(AttemptTokenIssuer.class)
                .issueForSandbox(
                        sandbox,
                        1,
                        "conversation:" + UUID.randomUUID(),
                        Instant.now().plusSeconds(600));
        assertThat(server.getBean(AttemptTokenVerifier.class)
                        .verifySandbox(token)
                        .sandboxId())
                .isEqualTo(sandbox);

        var http = client();
        for (var request : List.<WebTestClient.RequestHeadersSpec<?>>of(
                http.get().uri(ApiWebTestClient.root(server, ApiPath.of("/user"))),
                http.post()
                        .uri(ApiWebTestClient.root(
                                server,
                                ApiPath.of("/workspaces/example/practices/reviews/feedback/" + UUID.randomUUID()
                                        + "/retry"))))) {
            request.headers(headers -> headers.setBearerAuth(token))
                    .exchange()
                    .expectStatus()
                    .isUnauthorized()
                    .expectHeader()
                    .value(
                            HttpHeaders.WWW_AUTHENTICATE,
                            challenge -> assertThat(challenge).contains("invalid_token"))
                    .expectBody();
        }
    }

    /**
     * The components that keep one dedicated connection outside Hikari to {@code LISTEN}. Each opens it on first use, so
     * how many are connected at a given moment depends on timing.
     */
    private static final List<String> LISTENERS = List.of(
            "de.tum.cit.aet.hephaestus.mentor.conversation.ConversationLedgerNotifications",
            "de.tum.cit.aet.hephaestus.reviews.context.EvidenceErasureNotifications",
            "de.tum.cit.aet.hephaestus.aimodels.proxy.LlmPoolNotifications",
            "de.tum.cit.aet.hephaestus.agentruns.run.AgentRunNotifications",
            "de.tum.cit.aet.hephaestus.work.sync.push.SyncPushService");

    /**
     * While the server holds its entire configured pool, the pool's connections are all live and every other session
     * of the server is one of its listeners. Only client sessions count: an autovacuum worker on the database is not
     * the server's.
     */
    @Test
    void shouldHoldNoConnectionBesideItsPoolAndItsListeners() throws SQLException, ClassNotFoundException {
        var borrowed = new ArrayList<Connection>();
        try {
            var pool = server.getBean(HikariDataSource.class);
            assertThat(pool.getMaximumPoolSize()).isEqualTo(MAXIMUM_CONNECTIONS);
            assertThat(pool.getMinimumIdle()).isEqualTo(MINIMUM_IDLE);
            var pooled = new HashSet<Integer>();
            for (int i = 0; i < MAXIMUM_CONNECTIONS; i++) {
                var connection = pool.getConnection();
                borrowed.add(connection);
                pooled.add(backendPid(connection));
            }
            assertThat(pooled).hasSize(MAXIMUM_CONNECTIONS);
            int listeners = 0;
            for (String type : LISTENERS) {
                listeners += server.getBeanNamesForType(
                                ClassUtils.forName(type, ScrapeContractIntegrationTest.class.getClassLoader()))
                        .length;
            }
            var sessions = new HashSet<Integer>();
            try (var observer = DriverManager.getConnection(
                            Server.DATABASE.jdbcUrl(), Server.DATABASE.username(), Server.DATABASE.password());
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

    private static int backendPid(Connection connection) throws SQLException {
        try (var statement = connection.createStatement();
                var result = statement.executeQuery("SELECT pg_backend_pid()")) {
            assertThat(result.next()).isTrue();
            return result.getInt(1);
        }
    }

    private static WebTestClient client() {
        return WebTestClient.bindToServer()
                .responseTimeout(Duration.ofSeconds(30))
                .build();
    }

    private static String beanNameOf(StartupTimeline.TimelineEvent event) {
        for (StartupStep.Tag tag : event.getStartupStep().getTags()) {
            // The first caller asks for the bean or, with a leading &, for its factory.
            if ("beanName".equals(tag.getKey())) return BeanFactoryUtils.transformedBeanName(tag.getValue());
        }
        return "bean name not tagged";
    }

    /** The names that the rules select with {@code job="hephaestus"}. */
    private static Set<String> ruleMetrics() throws IOException {
        Set<String> metrics = roleMetrics(Files.readString(RULES));
        assertThat(metrics).as("the rules select role metrics").hasSizeGreaterThan(30);
        return metrics;
    }

    /** The names that the dashboards' panels select with {@code job="hephaestus"}. */
    private static Set<String> dashboardMetrics() throws IOException {
        Set<String> metrics = new TreeSet<>();
        try (Stream<Path> files = Files.list(DASHBOARDS)) {
            for (Path file :
                    files.filter(path -> path.toString().endsWith(".json")).toList()) {
                // A panel's expression is a JSON string, so its label quotes are escaped.
                metrics.addAll(roleMetrics(Files.readString(file).replace("\\\"", "\"")));
            }
        }
        assertThat(metrics).as("the dashboards select role metrics").hasSizeGreaterThan(10);
        return metrics;
    }

    private static Set<String> roleMetrics(String text) {
        Set<String> metrics = new TreeSet<>();
        var selector =
                Pattern.compile("([a-zA-Z_:][a-zA-Z0-9_:]*)\\{([^}]*)\\}").matcher(text);
        while (selector.find()) {
            if (selector.group(2).contains("job=\"hephaestus\"")
                    && !selector.group(1).equals("up")) {
                metrics.add(selector.group(1));
            }
        }
        return metrics;
    }

    /**
     * The {@code le} values that the rules select on each bucket family, without {@code +Inf}. PromQL matches a label
     * by its text, so the scrape must offer the same text, not only the same number.
     */
    private static Map<String, Set<String>> ruleBucketBounds() throws IOException {
        Map<String, Set<String>> bounds = new TreeMap<>();
        var selector = Pattern.compile("([a-zA-Z_:][a-zA-Z0-9_:]*_bucket)\\{([^}]*)\\}")
                .matcher(Files.readString(RULES));
        var le = Pattern.compile("\\ble=\"([^\"]+)\"");
        while (selector.find()) {
            if (!selector.group(2).contains("job=\"hephaestus\"")) continue;
            var bound = le.matcher(selector.group(2));
            if (bound.find() && !bound.group(1).equals("+Inf")) {
                bounds.computeIfAbsent(selector.group(1), ignored -> new TreeSet<>())
                        .add(bound.group(1));
            }
        }
        return bounds;
    }

    /** The exposition name and the meter names it can come from: without the histogram and unit suffixes. */
    private static Set<String> families(String metric) {
        Set<String> names = new TreeSet<>(Set.of(metric));
        for (String suffix : List.of("_bucket", "_count", "_sum")) {
            if (metric.endsWith(suffix)) names.add(metric.substring(0, metric.length() - suffix.length()));
        }
        for (String name : Set.copyOf(names)) {
            for (String suffix : List.of("_total", "_seconds")) {
                if (name.endsWith(suffix)) names.add(name.substring(0, name.length() - suffix.length()));
            }
        }
        return names;
    }

    private static Set<String> exportedNames(String scrape) {
        return seriesNames(scrape).collect(Collectors.toCollection(TreeSet::new));
    }

    /** The name of each series, once for each of its label sets. */
    private static Stream<String> seriesNames(String scrape) {
        return scrape.lines()
                .filter(line -> !line.isBlank() && !line.startsWith("#"))
                .map(line -> line.substring(0, line.indexOf('{') < 0 ? line.indexOf(' ') : line.indexOf('{')));
    }
}
