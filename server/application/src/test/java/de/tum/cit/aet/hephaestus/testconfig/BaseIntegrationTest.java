package de.tum.cit.aet.hephaestus.testconfig;

import de.tum.cit.aet.hephaestus.accounts.account.spi.AgentHandlerTestDoubles;
import de.tum.cit.aet.hephaestus.context.actions.outbox.WorkCommentAdapter;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionClients;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.DisconnectErasureCheck;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventHandler;
import de.tum.cit.aet.hephaestus.context.connections.integrations.quillroom.QuillroomConnection;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.OpenWork;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SourceSuppressions;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.actions.feedback.ScriptedGitLabTransport;
import de.tum.cit.aet.hephaestus.context.sync.inbox.ProviderEvent;
import de.tum.cit.aet.hephaestus.context.sync.inbox.ProviderEventReceiver;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataSteps;
import de.tum.cit.aet.hephaestus.reviews.checks.StoredChecks;
import de.tum.cit.aet.hephaestus.reviews.runs.BoardStorageData;
import de.tum.cit.aet.hephaestus.reviews.runs.MonitoredPullRequestData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewAdmissionData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewLookupData;
import de.tum.cit.aet.hephaestus.reviews.runs.SavedTrialInputs;
import de.tum.cit.aet.hephaestus.reviews.runs.WorkReadAccess;
import java.time.Instant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
// Allow bounded waits for database transactions in request tests.
@AutoConfigureWebTestClient(timeout = "30s")
@Import({
    FixtureSql.class,
    PersonDataSteps.class,
    AuditedRequestCheck.class,
    HttpInTransactionCheck.class,
    AuditedEchoController.class,
    ApiWebTestClient.class,
    TestSecurityConfig.class,
    TestAsyncConfiguration.class,
    SharedEventRecorder.class,
    StubInstallationRepositoryListing.class,
    SharedTestDoubles.class,
    AgentHandlerTestDoubles.class,
    WorkspaceEchoControllers.ScopedEchoController.class,
    WorkspaceEchoControllers.PersonalEchoController.class,
    WorkspaceEchoControllers.WorkspaceContextEchoController.class,
    ScriptedGitHubTransport.class,
    ScriptedGitLabTransport.class,
    // Stateless review fixtures: one shared import keeps every test that uses them in this context.
    ReviewIntegrationData.class,
    StoredChecks.class,
    PublishedCriteria.class,
    ReviewLookupData.class,
    ReviewAdmissionData.class,
    MonitoredPullRequestData.class,
    BoardStorageData.class,
    PracticeModelTestFixtures.class,
    DisconnectErasureCheck.class,
    WaitingConnectionReads.class,
    // A tool that only the tests have, with actions that no other code names.
    QuillroomConnection.Stored.class,
    WorkCommentAdapter.class,
})
// Webhook tests observe the handoff from HTTP to the inbox. Tests of a trial say whether the admin can open the work.
// Spring resets the spies after each test.
@MockitoSpyBean(
        types = {
            ProviderEventReceiver.class,
            ConnectionClients.class,
            OpenWork.class,
            SavedTrialInputs.class,
            SourceSuppressions.class,
            WorkReadAccess.class
        })
@Tag("integration")
@ExtendWith(RealAuthIntegrationTest.FirstOrganization.class)
@TestPropertySource(
        properties = {
            "hephaestus.features.flags.page-experience-metrics=true",
            "hephaestus.features.flags.browser-fault-reports=true",
            "hephaestus.llm.display-currency="
        })
public abstract class BaseIntegrationTest {
    @Autowired
    protected FixtureSql fixtureSql;

    @Autowired
    protected PersonDataSteps personDataSteps;

    @Autowired
    protected DatabaseTestUtils databaseTestUtils;

    @Autowired
    private SharedEventRecorder sharedEventRecorder;

    @Autowired
    private TransactionTemplate eventTransactions;

    @Autowired
    private ObjectMapper eventMapper;

    /** The repository as the application has it. A test passes this one to code under test that it creates itself. */
    @Autowired
    protected ConnectionRepository applicationConnections;

    /** Handles {@code payload} as the first attempt of an event that arrived now. No event is stored. */
    protected <T> void handleIn(long workspaceId, EventHandler handler, T payload) {
        handleIn(workspaceId, handler, payload, Instant.now());
    }

    protected <T> void handleIn(long workspaceId, EventHandler handler, T payload, Instant receivedAt) {
        TestEventAttempt.handleIn(
                workspaceId, handler, payload, TestEventAttempt.receivedAt(receivedAt, eventTransactions));
    }

    protected <T> void handleOn(long workspaceId, long connectionId, EventHandler handler, T payload) {
        handleOn(workspaceId, connectionId, handler, payload, Instant.now());
    }

    protected <T> void handleOn(
            long workspaceId, long connectionId, EventHandler handler, T payload, Instant receivedAt) {
        TestEventAttempt.handleIn(
                workspaceId,
                connectionId,
                handler,
                payload,
                TestEventAttempt.receivedAt(receivedAt, eventTransactions));
    }

    protected <T> void handle(EventHandler handler, T payload) {
        handle(handler, payload, Instant.now());
    }

    protected <T> void handle(EventHandler handler, T payload, Instant receivedAt) {
        TestEventAttempt.handle(handler, payload, TestEventAttempt.receivedAt(receivedAt, eventTransactions));
    }

    /** Handles {@code event} as its first attempt, but does not store it. */
    protected void handle(EventHandler handler, ProviderEvent event) {
        TestEventAttempt.handle(handler, event, eventTransactions, eventMapper);
    }

    @BeforeEach
    void deployRolesAgain() {
        databaseTestUtils.deployRolesAgain();
    }

    @BeforeEach
    void forgetEarlierAuditedRequests() {
        AuditedRequestCheck.reset();
        HttpInTransactionCheck.reset();
    }

    @BeforeEach
    void forgetEarlierEvents() {
        sharedEventRecorder.clear();
    }

    @AfterEach
    void auditedRequestsWroteTheirRows() {
        AuditedRequestCheck.assertNoViolations();
    }

    @AfterEach
    void noRequestLeftInATransaction() {
        HttpInTransactionCheck.assertNoViolations();
    }

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        // The roles as the chart runs them: the owner migrates, the application role reads and writes rows.
        var application = PostgreSQLTestContainer.application();
        var owner = PostgreSQLTestContainer.owner();
        registry.add("spring.datasource.url", application::jdbcUrl);
        registry.add("spring.datasource.username", application::username);
        registry.add("spring.datasource.password", application::password);
        registry.add("spring.liquibase.user", owner::username);
        registry.add("spring.liquibase.password", owner::password);

        // Nested REQUIRES_NEW transactions need a second connection while the outer transaction remains open.
        registry.add("spring.datasource.hikari.maximum-pool-size", () -> "10");
        // Each cached test context has its own pool, so an idle one holds no connection.
        registry.add("spring.datasource.hikari.minimum-idle", () -> "0");
        registry.add("spring.datasource.hikari.max-lifetime", () -> "300000"); // 5 minutes
        registry.add("spring.datasource.hikari.connection-timeout", () -> "10000"); // 10 seconds
        registry.add("spring.datasource.hikari.idle-timeout", () -> "10000"); // HikariCP's lowest
        registry.add("spring.datasource.hikari.validation-timeout", () -> "5000"); // 5 seconds
        registry.add("spring.datasource.hikari.leak-detection-threshold", () -> "10000"); // 10 seconds
        registry.add("spring.datasource.hikari.connection-test-query", () -> "SELECT 1");
    }
}
