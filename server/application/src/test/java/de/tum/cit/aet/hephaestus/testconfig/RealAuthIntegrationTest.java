package de.tum.cit.aet.hephaestus.testconfig;

import de.tum.cit.aet.hephaestus.accounts.auth.jwt.JwtSigningKeyService;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.LinkedIntegrationRows;
import de.tum.cit.aet.hephaestus.reviews.result.StoredResults;
import de.tum.cit.aet.hephaestus.reviews.review.BoardStorageData;
import de.tum.cit.aet.hephaestus.reviews.review.MonitoredPullRequestData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewAdmissionData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@TestPropertySource(
        properties = {
            "hephaestus.webapp.url=https://hephaestus.build",
            "hephaestus.auth.issuer=https://hephaestus.build"
        })
// A hang guard, not a latency budget: the 5s default failed whole suites whenever one request
// crossed it under CI load, reported as "Timeout on blocking read" with no failing assertion.
@AutoConfigureWebTestClient(timeout = "30s")
@Import({
    ApiWebTestClient.class,
    SharedTestDoubles.AgentRuntime.class,
    AuditedRequestCheck.class,
    StubClientMetadataSource.class,
    ReviewIntegrationData.class,
    StoredResults.class,
    ReviewAdmissionData.class,
    MonitoredPullRequestData.class,
    BoardStorageData.class,
    MeetingTransactions.class
})
@Tag("integration")
@MockitoSpyBean(types = LinkedIntegrationRows.class)
public abstract class RealAuthIntegrationTest {

    @Autowired
    private DatabaseTestUtils databaseTestUtils;

    @Autowired
    private JwtSigningKeyService signingKeyService;

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        RealAuthDatasource.register(registry);
    }

    @BeforeEach
    void cleanDatabase() {
        AuditedRequestCheck.reset();
        databaseTestUtils.cleanDatabase();
        signingKeyService.ensureActiveKey();
    }

    @AfterEach
    void auditedRequestsWroteTheirRows() {
        AuditedRequestCheck.assertNoViolations();
    }
}
