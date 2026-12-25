package de.tum.cit.aet.hephaestus.testconfig;

import de.tum.cit.aet.hephaestus.Application;
import de.tum.cit.aet.hephaestus.accounts.auth.consent.OwnConsentGate;
import de.tum.cit.aet.hephaestus.accounts.auth.oauth.LoopbackIssuer;
import de.tum.cit.aet.hephaestus.aimodels.productfeedback.DraftReportRunFixture;
import de.tum.cit.aet.hephaestus.connections.connection.DisconnectErasureCheck;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEvent;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventHandler;
import de.tum.cit.aet.hephaestus.delivery.notification.RegistryProbeConfiguration;
import de.tum.cit.aet.hephaestus.delivery.scm.gitlab.feedback.ScriptedGitLabTransport;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurnClaims;
import de.tum.cit.aet.hephaestus.reviews.handler.AgentHandlerTestDoubles;
import de.tum.cit.aet.hephaestus.reviews.review.MonitoredPullRequestData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewAdmissionData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewLookupData;
import de.tum.cit.aet.hephaestus.reviews.review.TeamStorageData;
import de.tum.cit.aet.hephaestus.reviews.scan.ScanReportTestData;
import de.tum.cit.aet.hephaestus.workspaces.GitLabSetupAnswers;
import de.tum.cit.aet.hephaestus.workspaces.PracticeModelTestFixtures;
import java.time.Instant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.support.TransactionTemplate;

@ServerTestListeners
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
// Without the class, Spring Boot searches the class path for it again for the package of each test class. Do not name
// it
// in @SpringBootTest: Spring adds that class once for each level of inheritance, and each count is another application.
@ContextConfiguration(classes = Application.class)
@ActiveProfiles("test")
// Allow bounded waits for database transactions in request tests.
@AutoConfigureWebTestClient(timeout = "30s")
@Import({
    AuditedRequestCheck.class,
    HttpInTransactionCheck.class,
    AuditedEchoController.class,
    ApiWebTestClient.class,
    TestRequests.class,
    TestSecurityConfig.class,
    TestAsyncConfiguration.class,
    // What a real sign-in asks: the client's metadata, the issuer and the consent of the person.
    StubClientMetadataSource.class,
    LoopbackIssuer.class,
    OwnConsentGate.class,
    SharedEventRecorder.class,
    StubInstallationRepositoryListing.class,
    SharedTestDoubles.class,
    OwnDoubles.class,
    RegistryProbeConfiguration.class,
    GitLabSetupAnswers.Configuration.class,
    DraftReportRunFixture.class,
    AgentHandlerTestDoubles.class,
    WorkspaceEchoControllers.ScopedEchoController.class,
    WorkspaceEchoControllers.PersonalEchoController.class,
    WorkspaceEchoControllers.WorkspaceContextEchoController.class,
    ScriptedGitHubTransport.class,
    ScriptedGitLabTransport.class,
    // Stateless review fixtures: one shared import keeps every test that uses them in this context.
    // ScanReportTestData needs the server role, which every subclass keeps.
    ReviewIntegrationData.class,
    ReviewLookupData.class,
    ReviewAdmissionData.class,
    MonitoredPullRequestData.class,
    ScanReportTestData.class,
    TeamStorageData.class,
    ConversationTurnClaims.class,
    PracticeModelTestFixtures.class,
    DisconnectErasureCheck.class,
})
@Tag("integration")
@ResourceLock(providers = IsolatedTests.class)
@TestPropertySource(
        properties = {
            // The public address of production, with the hosts of its workspaces.
            "hephaestus.workspace.public-hosts.enabled=true",
            "hephaestus.workspace.public-hosts.base-domain=hephaestus.build",
            "hephaestus.webapp.url=https://hephaestus.build",
            "hephaestus.auth.issuer=https://hephaestus.build",
            // The MCP resource of one workspace, whose client token McpTokenRestRefusalIntegrationTest tries at the
            // REST API. To every other test, the audience is only a name.
            "hephaestus.auth.audience=https://hephaestus.build/api/workspaces/mcp-audience-overlap/mcp",
            "hephaestus.auth.dev-login-enabled=true",
            "hephaestus.auth.bootstrap-admins=school:@ada,school:admin-subject",
            "hephaestus.consent.research-organization=AET",
            "hephaestus.features.flags.page-experience-metrics=true",
            "hephaestus.features.flags.browser-fault-reports=true",
            "hephaestus.llm.display-currency=",
            "hephaestus.email.from=noreply@hephaestus.test"
        })
public abstract class BaseIntegrationTest {

    @Autowired
    protected DatabaseTestUtils databaseTestUtils;

    @Autowired
    private SharedEventRecorder sharedEventRecorder;

    @Autowired
    private TransactionTemplate eventTransactions;

    /** Handles {@code payload} as the first attempt of an event that arrived now. No event is stored. */
    protected <T> void handle(ProviderEventHandler<T> handler, T payload) {
        handle(handler, payload, Instant.now());
    }

    protected <T> void handle(ProviderEventHandler<T> handler, T payload, Instant receivedAt) {
        handler.handle(payload, TestEventAttempt.receivedAt(receivedAt, eventTransactions));
    }

    /** Handles {@code event} as its first attempt, but does not store it. */
    protected void handle(ProviderEventHandler<?> handler, ProviderEvent event) {
        TestEventAttempt.handle(handler, event, eventTransactions);
    }

    @BeforeEach
    void forgetEarlierEvents() {
        sharedEventRecorder.testStarts();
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
        // The roles as the chart runs them: the owner migrates, the application role reads and writes rows. Each value
        // waits for the database only when Spring asks for it, so the scan runs beside EarlyDatabase.
        registry.add(
                "spring.datasource.url",
                () -> PostgreSQLTestContainer.migratedApplication().jdbcUrl());
        registry.add(
                "spring.datasource.username",
                () -> PostgreSQLTestContainer.application().username());
        registry.add(
                "spring.datasource.password",
                () -> PostgreSQLTestContainer.application().password());
        registry.add(
                "spring.liquibase.user", () -> PostgreSQLTestContainer.owner().username());
        registry.add(
                "spring.liquibase.password",
                () -> PostgreSQLTestContainer.owner().password());

        // Tests run beside each other, and a nested REQUIRES_NEW transaction needs a second connection.
        registry.add("spring.datasource.hikari.maximum-pool-size", () -> "40");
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
