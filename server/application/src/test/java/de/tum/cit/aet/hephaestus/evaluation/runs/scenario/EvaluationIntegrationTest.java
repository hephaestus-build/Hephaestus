package de.tum.cit.aet.hephaestus.evaluation.runs.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.signin.jwt.HephaestusJwtIssuer;
import de.tum.cit.aet.hephaestus.accounts.signin.jwt.RevocationAwareJwtDecoder;
import de.tum.cit.aet.hephaestus.accounts.signin.jwt.TokenConstraints;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionRequest;
import de.tum.cit.aet.hephaestus.context.commands.action.AgentActions;
import de.tum.cit.aet.hephaestus.context.commands.action.RestoreScope;
import de.tum.cit.aet.hephaestus.context.connections.contract.Event;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventHandler;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemEventRecorded;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemEventService;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.FoundBy;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEventInput;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEventName;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.sync.inbox.InboxArrivals;
import de.tum.cit.aet.hephaestus.context.sync.inbox.ProviderEventConsumer;
import de.tum.cit.aet.hephaestus.context.sync.inbox.ProviderEventStore;
import de.tum.cit.aet.hephaestus.notifications.delivery.email.EmailAdapter;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.time.ControlledClock;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.platform.testmode.EvaluationObservations;
import de.tum.cit.aet.hephaestus.reviews.requests.ReviewStarts;
import de.tum.cit.aet.hephaestus.testconfig.ApiWebTestClient;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.OccasionHistory;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.ProviderEvents;
import de.tum.cit.aet.hephaestus.testconfig.RealAuthIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.TestAsyncConfiguration;
import de.tum.cit.aet.hephaestus.testconfig.TestEntities;
import de.tum.cit.aet.hephaestus.testconfig.TestSecurityConfig;
import de.tum.cit.aet.hephaestus.testconfig.UnboundEntryPoint;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import mockwebserver3.Dispatcher;
import mockwebserver3.MockResponse;
import mockwebserver3.MockWebServer;
import mockwebserver3.RecordedRequest;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.core.task.AsyncTaskExecutor;
import org.springframework.core.task.SimpleAsyncTaskExecutor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.scheduling.annotation.Async;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.JsonNodeFactory;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"hephaestus.evaluation.controlled-clock.enabled=true", "hephaestus.auth.assurance-enforced=false"
        })
@ActiveProfiles("test")
@AutoConfigureWebTestClient(timeout = "30s")
@Import({
    EvaluationIntegrationTest.EventHandlerConfiguration.class,
    FixtureSql.class,
    TestSecurityConfig.class,
    TestAsyncConfiguration.class
})
@Tag("integration")
@ExtendWith(RealAuthIntegrationTest.FirstOrganization.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class EvaluationIntegrationTest {

    private static final PostgreSQLTestContainer.TestDatabase DATABASE =
            PostgreSQLTestContainer.createApplicationDatabase("controlled_evaluation");
    private static final MockWebServer COLLECTOR = new MockWebServer();
    private static final AtomicReference<@Nullable CountDownLatch> COLLECTOR_ACK = new AtomicReference<>();

    @Autowired
    private WebTestClient http;

    @Autowired
    private ApplicationContext context;

    @Autowired
    @FixtureSql.Rows
    private JdbcClient jdbc;

    @Autowired
    private FixtureSql fixtures;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private IdentityRepository identities;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private ControlledClock clock;

    @Autowired
    private HephaestusJwtIssuer issuer;

    @Autowired
    private RevocationAwareJwtDecoder decoder;

    @Autowired
    private EvaluationObservations observations;

    @Autowired
    private ProviderEventStore events;

    @Autowired
    private ProviderEventConsumer consumer;

    @Autowired
    private AgentActions actions;

    @Autowired
    private EvaluationRunListener runListener;

    private long adminId;

    @DynamicPropertySource
    static void configureScenario(DynamicPropertyRegistry registry) {
        registry.add("spring.liquibase.enabled", () -> false);
        registry.add("spring.datasource.url", DATABASE::jdbcUrl);
        registry.add("spring.datasource.username", DATABASE::username);
        registry.add("spring.datasource.password", DATABASE::password);
        COLLECTOR.setDispatcher(new Dispatcher() {
            @Override
            public MockResponse dispatch(RecordedRequest request) throws InterruptedException {
                var ack = COLLECTOR_ACK.get();
                int status = ack == null || ack.await(10, TimeUnit.SECONDS) ? 204 : 503;
                return new MockResponse.Builder().code(status).build();
            }
        });
        try {
            COLLECTOR.start();
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
        registry.add(
                "hephaestus.evaluation.controlled-clock.collector-url",
                () -> COLLECTOR.url("/events").toString());
    }

    @AfterAll
    static void closeCollector() throws IOException {
        COLLECTOR.close();
    }

    @BeforeEach
    void createAdministrator() {
        assertThat(jdbc.sql("SELECT current_database()").query(String.class).single())
                .isEqualTo("controlled_evaluation");
        var administrator = new Account("Evaluation administrator");
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
        adminId = fixtures.read(
                rows -> Objects.requireNonNull(accounts.save(administrator).getId()));
    }

    @Test
    @UnboundEntryPoint
    void shouldNameTheProviderEventAtTheDeadlineAndSettleAfterItsRunEnds() throws Exception {
        long workspace = newWorkspace();
        long item = newItem(workspace);
        String delivery = UUID.randomUUID().toString();
        assertThat(fixtures.first()
                        .bind()
                        .call(() -> events.store(List.of(new InboxArrivals.Arrival(
                                workspace,
                                IntegrationKind.GITHUB,
                                "github.evaluation.repo.scenario",
                                delivery,
                                false,
                                ProviderEvents.details(),
                                ("{\"workspace\":" + workspace + ",\"item\":" + item + "}")
                                        .getBytes(StandardCharsets.UTF_8))))))
                .isEqualTo(1);
        long id = jdbc.sql("SELECT id FROM provider_event WHERE delivery_key = :delivery")
                .param("delivery", delivery)
                .query(Long.class)
                .single();

        settle(50)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.settled")
                .isEqualTo(false)
                .jsonPath("$.blocking[0].id")
                .isEqualTo(Long.toString(id))
                .jsonPath("$.blocking[0].queue")
                .isEqualTo("provider_event")
                .jsonPath("$.blocking[0].state")
                .isEqualTo("QUEUED");

        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var awaiting = CompletableFuture.supplyAsync(() -> settle(10_000), executor);
            assertThat(fixtures.first().bind().call(consumer::claimAndHandle)).isTrue();
            assertThat(jdbc.sql("SELECT state FROM provider_event WHERE id = :id")
                            .param("id", id)
                            .query(String.class)
                            .single())
                    .isEqualTo("DONE");
            try {
                assertThat(runListener.awaitStart()).isTrue();
                UUID publication = jdbc.sql("SELECT id FROM event_publication WHERE listener_id LIKE '%queueRun%'")
                        .query(UUID.class)
                        .single();
                settle(50)
                        .expectStatus()
                        .isOk()
                        .expectBody()
                        .jsonPath("$.settled")
                        .isEqualTo(false)
                        .jsonPath("$.blocking[?(@.queue == 'event_publication')].id")
                        .isEqualTo(List.of(publication.toString()));
            } finally {
                runListener.release();
            }

            var owner = PostgreSQLTestContainer.ownerJdbc(DATABASE);
            UUID run = await().atMost(5, TimeUnit.SECONDS)
                    .until(
                            () -> owner
                                    .queryForList(
                                            "SELECT run_id FROM review_assignment WHERE workspace_id = ?",
                                            UUID.class,
                                            workspace)
                                    .stream()
                                    .findFirst(),
                            Optional::isPresent)
                    .orElseThrow();
            blocks(run, "WAITS_FOR_START");
            owner.update("UPDATE review_assignment SET start_ack_at = now() WHERE run_id = ?", run);
            blocks(run, "RUNNING");
            assertThat(awaiting).isNotDone();

            owner.update("UPDATE review_assignment SET ended_at = now() WHERE run_id = ?", run);

            awaiting.get(12, TimeUnit.SECONDS)
                    .expectStatus()
                    .isOk()
                    .expectBody()
                    .jsonPath("$.settled")
                    .isEqualTo(true);
        }
    }

    private void blocks(UUID run, String state) {
        settle(50)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.settled")
                .isEqualTo(false)
                // Not at a fixed index: the publication that made the run can still be open and sorts first.
                .jsonPath("$.blocking[?(@.queue == 'review_run')].id")
                .isEqualTo(List.of(run.toString()))
                .jsonPath("$.blocking[?(@.queue == 'review_run')].state")
                .isEqualTo(List.of(state));
    }

    @Test
    void shouldReportAProviderEventWithoutAWorkspace() {
        String delivery = UUID.randomUUID().toString();
        assertThat(events.store(List.of(new InboxArrivals.Arrival(
                        null,
                        IntegrationKind.GITHUB,
                        "github.evaluation.installation.scenario",
                        delivery,
                        false,
                        ProviderEvents.details(),
                        "{}".getBytes(StandardCharsets.UTF_8)))))
                .isEqualTo(1);
        long id = jdbc.sql("SELECT id FROM provider_event WHERE delivery_key = :delivery")
                .param("delivery", delivery)
                .query(Long.class)
                .single();
        try {
            settle(50)
                    .expectStatus()
                    .isOk()
                    .expectBody()
                    .jsonPath("$.blocking[?(@.queue == 'provider_event')].id")
                    .isEqualTo(List.of(Long.toString(id)));
        } finally {
            jdbc.sql("DELETE FROM provider_event WHERE id = :id")
                    .param("id", id)
                    .update();
        }
    }

    @Test
    void shouldReportAnInstanceActionWithoutAWorkspace() {
        String key = "evaluation:" + UUID.randomUUID();
        UUID id = actions.enqueue(ActionRequest.keyedByIdempotency(
                EmailAdapter.KIND,
                null,
                key,
                key,
                JsonNodeFactory.instance.objectNode(),
                new ActionRequest.Options(null, 3, null, null, RestoreScope.NotNeeded.INSTANCE)));
        try {
            settle(50)
                    .expectStatus()
                    .isOk()
                    .expectBody()
                    .jsonPath("$.blocking[?(@.queue == 'agent_action')].id")
                    .isEqualTo(List.of(id.toString()));
        } finally {
            jdbc.sql("DELETE FROM agent_action WHERE id = :id").param("id", id).update();
        }
    }

    @Test
    void shouldNotSettleWhileASessionCannotAnswer() {
        long workspace = newWorkspace();
        long account = EvaluationFixtures.developer(accounts, identities, providers);
        String address = "personal:" + workspace + "/" + account;
        var owner = PostgreSQLTestContainer.ownerJdbc(DATABASE);
        owner.update(
                "INSERT INTO session (address, workspace_id, account_id, state, created_at) VALUES (?, ?, ?, 'OPEN', now())",
                address,
                workspace,
                account);
        try {
            // The runtime of this server does not answer, so nobody can say whether a turn is open.
            settle(50)
                    .expectStatus()
                    .isOk()
                    .expectBody()
                    .jsonPath("$.settled")
                    .isEqualTo(false)
                    .jsonPath("$.blocking[?(@.queue == 'session')].id")
                    .isEqualTo(List.of(address))
                    .jsonPath("$.blocking[?(@.queue == 'session')].state")
                    .isEqualTo(List.of("UNKNOWN"));
        } finally {
            owner.update("DELETE FROM session WHERE address = ?", address);
        }
    }

    @Test
    void shouldWaitForTheObserverAndSendItTheIdOfARecordThatWasRead() throws Exception {
        long workspace = newWorkspace();
        UUID record = UUID.randomUUID();

        var ack = new CountDownLatch(1);
        COLLECTOR_ACK.set(ack);
        try {
            observations.record(new EvaluationObservations.RecordRead(workspace, record));
            settle(500)
                    .expectStatus()
                    .isOk()
                    .expectBody()
                    .jsonPath("$.settled")
                    .isEqualTo(false)
                    // Not at a fixed index: work that changes during the last read adds an entry that sorts first.
                    .jsonPath("$.blocking[?(@.queue == 'observer' && @.state == 'UNDELIVERED')]")
                    .isNotEmpty();
        } finally {
            ack.countDown();
            COLLECTOR_ACK.set(null);
        }
        settle(5_000).expectStatus().isOk().expectBody().jsonPath("$.watermark").isNumber();

        var bodies = new ArrayList<String>();
        int received = COLLECTOR.getRequestCount();
        for (int i = 0; i < received; i++) {
            var request = Objects.requireNonNull(COLLECTOR.takeRequest(1, TimeUnit.SECONDS));
            bodies.add(Objects.requireNonNull(request.getBody()).utf8());
        }
        assertThat(bodies).anyMatch(body -> body.contains(record.toString()) && body.contains("RecordRead"));
    }

    @Test
    void shouldKeepTheAdministratorTokenUsableWhenTheClockAdvances() {
        long memberId = EvaluationFixtures.developer(accounts, identities, providers);
        var token = issuer.issue(adminId, TokenConstraints.session(null, null), null);
        String instant = "2035-03-04T05:06:07Z";
        http.post()
                .uri(ApiWebTestClient.root(context, "/internal/evaluation/clock"))
                .headers(h -> h.setBearerAuth("mock-jwt-member-" + memberId))
                .bodyValue(Map.of("instant", instant))
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody();
        http.post()
                .uri(ApiWebTestClient.root(context, "/internal/evaluation/clock"))
                .headers(h -> h.setBearerAuth("mock-jwt-admin-" + adminId))
                .bodyValue(Map.of("instant", instant))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.instant")
                .isEqualTo(instant);
        assertThat(clock.instant()).isEqualTo(Instant.parse(instant));
        assertThat(decoder.decode(token.value()).getSubject()).isEqualTo(Long.toString(adminId));
        assertThat(jdbc.sql("SELECT clock_timestamp() < CAST(:instant AS timestamptz)")
                        .param("instant", instant)
                        .query(Boolean.class)
                        .single())
                .isTrue();
    }

    @Test
    void shouldProcessLapsedItemEventsWhenTheClockAdvancesWithoutAnAgentRuntime() {
        long workspace = newWorkspace();
        long item = newItem(workspace);
        Instant recordedAt = clock.instant();
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO item_event (id, workspace_id, item_id, name, item_version, recorded_at,
                  found_by) VALUES (:id,:workspace,:item,'github.pull_request.evaluation','fixture-version',CAST(:recordedAt AS timestamptz),'WEBHOOK')
                """)
                .param("id", id)
                .param("workspace", workspace)
                .param("item", item)
                .param("recordedAt", recordedAt.toString())
                .update();
        var owner = PostgreSQLTestContainer.ownerJdbc(DATABASE);
        OccasionHistory.decide(owner, id, "WAITING", "MODEL_UNAVAILABLE", recordedAt.plus(Duration.ofHours(1)));

        setClock(recordedAt.plus(Duration.ofHours(2)));
        settle(5_000)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.settled")
                .isEqualTo(true)
                .jsonPath("$.future[?(@.id == '" + id + "')].queue")
                .isEqualTo(List.of("review_occasion"));

        setClock(recordedAt.plus(Duration.ofDays(8)));

        assertThat(owner.queryForObject("SELECT state FROM review_occasion WHERE id=?", String.class, id))
                .isEqualTo("EXPIRED");
        settle(5_000).expectStatus().isOk().expectBody().jsonPath("$.settled").isEqualTo(true);
    }

    private void setClock(Instant instant) {
        http.post()
                .uri(ApiWebTestClient.root(context, "/internal/evaluation/clock"))
                .headers(h -> h.setBearerAuth("mock-jwt-admin-" + adminId))
                .bodyValue(Map.of("instant", instant.toString()))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody();
    }

    private long newItem(long workspace) {
        var kind = new ItemKind(ItemKind.GITHUB_PULL_REQUEST);
        // The evaluation installation has its own database. Use its connection for both fixture writes.
        return fixtures.read(rows -> WorkFixtures.supply(
                        workspace, WorkFixtures.active(workspace, kind), kind, Long.toString(workspace), null)
                .itemId());
    }

    private long newWorkspace() {
        return fixtures.read(rows -> workspaces
                .save(TestEntities.activeWorkspace("evaluation-" + UUID.randomUUID()))
                .getId());
    }

    private WebTestClient.ResponseSpec settle(long timeoutMillis) {
        return http.post()
                .uri(ApiWebTestClient.root(context, "/internal/evaluation/settle"))
                .headers(h -> h.setBearerAuth("mock-jwt-admin-" + adminId))
                .bodyValue(Map.of("timeoutMillis", timeoutMillis))
                .exchange();
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class EventHandlerConfiguration {

        /** An occasion waits here until it lapses. With an agent runtime the pass would decide it. */
        @Bean
        @Primary
        ReviewStarts noReviewStarts() {
            return new ReviewStarts(false);
        }

        @Bean
        EventHandler evaluationEventHandler(ItemEventService events, ControlledClock clock) {
            return new EventHandler() {
                @Override
                public String tool() {
                    return IntegrationKind.GITHUB.path();
                }

                @Override
                public String eventName() {
                    return "repository.scenario";
                }

                @Override
                public Answer handle(Event delivery, EventSteps attempt) {
                    JsonNode payload = JsonMapper.shared().readTree(delivery.content());
                    long workspace = payload.path("workspace").asLong();
                    long item = payload.path("item").asLong();
                    var _ = events.record(new ItemEventInput(
                            workspace,
                            item,
                            new ItemEventName("github.pull_request.evaluation"),
                            "fixture-version",
                            clock.instant(),
                            FoundBy.WEBHOOK,
                            null,
                            null));
                    return new Answer.Done();
                }
            };
        }

        /** Like the executors of the server, it takes the organization of the publisher along. */
        @Bean
        AsyncTaskExecutor evaluationRunExecutor() {
            var executor = new SimpleAsyncTaskExecutor("evaluation-run-");
            executor.setVirtualThreads(true);
            executor.setTaskDecorator(OrganizationJobs.taskDecorator());
            return executor;
        }

        @Bean
        EvaluationRunListener evaluationRunListener(OwnerScope owners, JdbcClient jdbc) {
            return new EvaluationRunListener(owners, jdbc);
        }
    }

    static class EvaluationRunListener {
        private final OwnerScope owners;
        private final JdbcClient jdbc;
        private final CountDownLatch started = new CountDownLatch(1);
        private final CountDownLatch release = new CountDownLatch(1);

        EvaluationRunListener(OwnerScope owners, JdbcClient jdbc) {
            this.owners = owners;
            this.jdbc = jdbc;
        }

        public boolean awaitStart() throws InterruptedException {
            return started.await(5, TimeUnit.SECONDS);
        }

        public void release() {
            release.countDown();
        }

        @Async("evaluationRunExecutor")
        @ApplicationModuleListener
        public void queueRun(ItemEventRecorded event) throws InterruptedException {
            started.countDown();
            if (!release.await(5, TimeUnit.SECONDS))
                throw new IllegalStateException("The test did not release the listener");
            owners.ofWorkspaceJob(event.workspaceId());
            var review = UUID.randomUUID();
            jdbc.sql("""
                    INSERT INTO review (id, workspace_id, item_id, item_kind, kind, item_version, origin, ordered_at,
                      version_kind, audience)
                    SELECT :review, workspace_id, id, kind, 'ITEM', 'v1', 'REQUEST', now(), 'ITEM_REVISION', 'PERSONAL'
                    FROM item WHERE workspace_id = :workspace
                    """)
                    .param("review", review)
                    .param("workspace", event.workspaceId())
                    .update();
            jdbc.sql("""
                    INSERT INTO review_assignment (run_id, workspace_id, review_id, workflow_version, dependencies,
                      queued_at, last_position)
                    VALUES (gen_random_uuid(), :workspace, :review, '{}', '[]', now(), 0)
                    """)
                    .param("workspace", event.workspaceId())
                    .param("review", review)
                    .update();
        }
    }
}
