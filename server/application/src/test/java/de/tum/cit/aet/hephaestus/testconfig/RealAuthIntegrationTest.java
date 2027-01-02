package de.tum.cit.aet.hephaestus.testconfig;

import de.tum.cit.aet.hephaestus.accounts.identities.LinkedIntegrationRows;
import de.tum.cit.aet.hephaestus.accounts.signin.jwt.JwtSigningKeyService;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.reviews.checks.StoredChecks;
import de.tum.cit.aet.hephaestus.reviews.runs.BoardStorageData;
import de.tum.cit.aet.hephaestus.reviews.runs.MonitoredPullRequestData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewAdmissionData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData;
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
    FixtureSql.class,
    ApiWebTestClient.class,
    SharedTestDoubles.AgentRuntime.class,
    AuditedRequestCheck.class,
    StubClientMetadataSource.class,
    PublishedCriteria.class,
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
    @Autowired
    protected FixtureSql fixtureSql;

    /** A direct service call stands in for its caller. An entry point must select its own organization. */
    public static final class FirstOrganization implements InvocationInterceptor {
        private static void run(Invocation<@Nullable Void> invocation, ExtensionContext context, boolean test)
                throws Throwable {
            if (context.getRequiredTestInstances()
                    .findInstance(RealAuthIntegrationTest.class)
                    .isEmpty()) {
                select(invocation, context, test);
                return;
            }
            RealAuthDatasource.fixtures().call(() -> {
                select(invocation, context, test);
                return null;
            });
        }

        private static void select(Invocation<@Nullable Void> invocation, ExtensionContext context, boolean test)
                throws Throwable {
            // A nested test class uses the workspace of the class around it.
            var caller = context.getRequiredTestInstances().findInstance(ServiceWorkspace.class);
            // Setup and cleanup stand in for callers. Only the test method is the entry point.
            if (context.getRequiredTestClass().isAnnotationPresent(UnboundEntryPoint.class)
                    || (test && context.getRequiredTestMethod().isAnnotationPresent(UnboundEntryPoint.class))) {
                // A nested class of entry points keeps the fixtures of the class around it, but not its workspace.
                if (context.getRequiredTestInstance() instanceof ServiceWorkspace)
                    throw new IllegalStateException(
                            "@UnboundEntryPoint cannot use ServiceWorkspace. The entry point must select its own workspace.");
                invocation.proceed();
                return;
            }
            var organization = OrganizationContext.current().orElseGet(() -> {
                var jdbc = SpringExtension.getApplicationContext(context).getBean(JdbcTemplate.class);
                return TestUserConfig.firstOrganization(jdbc);
            });
            organization.bind().call(() -> {
                if (test
                        && caller.isPresent()
                        && !(context.getRequiredTestInstance() instanceof ServiceWorkspace.SelectedByTest)
                        && OrganizationJobs.currentWorkspace().isEmpty())
                    return OrganizationJobs.workspace(caller.orElseThrow().serviceWorkspaceId())
                            .call(invocation::proceed);
                return invocation.proceed();
            });
        }

        @Override
        public void interceptBeforeEachMethod(
                Invocation<@Nullable Void> invocation,
                ReflectiveInvocationContext<Method> method,
                ExtensionContext context)
                throws Throwable {
            run(invocation, context, false);
        }

        @Override
        public void interceptTestMethod(
                Invocation<@Nullable Void> invocation,
                ReflectiveInvocationContext<Method> method,
                ExtensionContext context)
                throws Throwable {
            run(invocation, context, true);
        }

        @Override
        public void interceptTestTemplateMethod(
                Invocation<@Nullable Void> invocation,
                ReflectiveInvocationContext<Method> method,
                ExtensionContext context)
                throws Throwable {
            run(invocation, context, true);
        }

        @Override
        public void interceptAfterEachMethod(
                Invocation<@Nullable Void> invocation,
                ReflectiveInvocationContext<Method> method,
                ExtensionContext context)
                throws Throwable {
            run(invocation, context, false);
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
