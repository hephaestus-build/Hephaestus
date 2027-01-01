package de.tum.cit.aet.hephaestus.testconfig;

import de.tum.cit.aet.hephaestus.accounts.auth.jwt.JwtSigningKeyService;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.LinkedIntegrationRows;
import de.tum.cit.aet.hephaestus.reviews.check.StoredChecks;
import de.tum.cit.aet.hephaestus.reviews.review.BoardStorageData;
import de.tum.cit.aet.hephaestus.reviews.review.MonitoredPullRequestData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewAdmissionData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.lang.reflect.Method;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.junit.jupiter.api.extension.InvocationInterceptor;
import org.junit.jupiter.api.extension.ReflectiveInvocationContext;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.context.junit.jupiter.SpringExtension;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@TestPropertySource(
        properties = {
            "hephaestus.webapp.url=https://hephaestus.build",
            "hephaestus.auth.issuer=https://hephaestus.build",
            "hephaestus.auth.passkeys.rp-id=hephaestus.build",
            "hephaestus.auth.passkeys.allowed-origins=https://hephaestus.build"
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
    StoredChecks.class,
    ReviewAdmissionData.class,
    MonitoredPullRequestData.class,
    BoardStorageData.class,
    MeetingTransactions.class
})
@Tag("integration")
@ExtendWith(RealAuthIntegrationTest.FirstOrganization.class)
@MockitoSpyBean(types = LinkedIntegrationRows.class)
public abstract class RealAuthIntegrationTest {

    /** The test selects each host itself, including when it prepares its fixtures. */
    @Target(ElementType.TYPE)
    @Retention(RetentionPolicy.RUNTIME)
    public @interface SeveralOrganizations {}

    /** HTTP chooses its own host. Direct fixture calls on the test thread use the issuer's organization. */
    static final class FirstOrganization implements InvocationInterceptor {
        private static void run(Invocation<@Nullable Void> invocation, ExtensionContext context) throws Throwable {
            if (context.getRequiredTestClass().isAnnotationPresent(SeveralOrganizations.class)) {
                invocation.proceed();
                return;
            }
            var jdbc = SpringExtension.getApplicationContext(context).getBean(JdbcTemplate.class);
            TestUserConfig.firstOrganization(jdbc).bind().call(invocation::proceed);
        }

        @Override
        public void interceptBeforeEachMethod(
                Invocation<@Nullable Void> invocation,
                ReflectiveInvocationContext<Method> method,
                ExtensionContext context)
                throws Throwable {
            run(invocation, context);
        }

        @Override
        public void interceptTestMethod(
                Invocation<@Nullable Void> invocation,
                ReflectiveInvocationContext<Method> method,
                ExtensionContext context)
                throws Throwable {
            run(invocation, context);
        }

        @Override
        public void interceptTestTemplateMethod(
                Invocation<@Nullable Void> invocation,
                ReflectiveInvocationContext<Method> method,
                ExtensionContext context)
                throws Throwable {
            run(invocation, context);
        }

        @Override
        public void interceptAfterEachMethod(
                Invocation<@Nullable Void> invocation,
                ReflectiveInvocationContext<Method> method,
                ExtensionContext context)
                throws Throwable {
            run(invocation, context);
        }
    }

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
