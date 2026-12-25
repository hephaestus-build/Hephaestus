package de.tum.cit.aet.hephaestus.accounts.auth.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.accounts.auth.metrics.AuthMetrics;
import de.tum.cit.aet.hephaestus.platform.web.RequestRoutes;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import jakarta.servlet.FilterChain;
import java.time.Duration;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DelegatingDataSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.ObjectMapper;

/**
 * The instance's only bucket store is PostgreSQL: two filters that share the context's resolver
 * behave like two server replicas and draw on one persisted budget.
 */
class AuthRateLimitStoreIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private BucketResolver buckets;

    @Autowired
    private AuthRateLimitProperties configured;

    @Autowired
    private RequestRoutes routes;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private AuthMetrics metrics;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private ConfigurableEnvironment environment;

    @Test
    void shouldShareOneLimitAcrossReplicasThroughThePostgresStore() throws Exception {
        // The test profile turns the filter off; this test turns it on with a small budget for client approval.
        var properties = new AuthRateLimitProperties(
                true,
                new AuthRateLimitProperties.Limit(2, Duration.ofHours(1)),
                configured.refresh(),
                configured.clientSession(),
                configured.deleteUser(),
                configured.export(),
                configured.conversationTurns(),
                configured.reviewRequest(),
                configured.syncTrigger(),
                configured.gitlabTokenValidation(),
                configured.mcpCall(),
                configured.publicActivity(),
                configured.publicUsage(),
                configured.browserReports(),
                configured.hostPairing(),
                configured.hostCodeEntry(),
                configured.hostSession(),
                configured.hostSubmission(),
                configured.hostReviewRead(),
                configured.openRequest(),
                configured.providerCall(),
                configured.modelCheck(),
                configured.startWork(),
                configured.fileExport());
        var first = new AuthRateLimitFilter(properties, buckets, routes, objectMapper, metrics);
        var second = new AuthRateLimitFilter(properties, buckets, routes, objectMapper, metrics);
        String clientIp = "2001:db8::" + Integer.toHexString(UUID.randomUUID().hashCode() & 0xffff);
        String key = "oauth-authz:ip:" + clientIp;
        try {
            assertThat(authorize(first, clientIp).getStatus()).isEqualTo(200);
            assertThat(authorize(second, clientIp).getStatus()).isEqualTo(200);
            assertThat(authorize(first, clientIp).getStatus()).isEqualTo(429);
            assertThat(jdbc.queryForObject(
                            "SELECT COUNT(*) FROM auth_rate_limit_bucket WHERE id = ? AND state IS NOT NULL AND expires_at IS NOT NULL",
                            Long.class,
                            key))
                    .isEqualTo(1);
        } finally {
            jdbc.update("DELETE FROM auth_rate_limit_bucket WHERE id = ?", key);
        }
    }

    /**
     * The filter that the server wires, with the configured limit and the server's store. The test profile turns the
     * limits off, so {@link AuthRateLimitConfig} runs once more with them on.
     */
    @Test
    void shouldRefuseAClientApprovalAfterTheConfiguredLimitWithTheFilterOfTheServer() {
        String clientIp = "2001:db8:1::" + Integer.toHexString(UUID.randomUUID().hashCode() & 0xffff);
        String key = "oauth-authz:ip:" + clientIp;
        try {
            new ApplicationContextRunner()
                    .withInitializer(server -> server.getEnvironment().merge(environment))
                    .withPropertyValues("hephaestus.auth.rate-limit.enabled=true")
                    .withUserConfiguration(Limits.class, AuthRateLimitConfig.class)
                    // A second context closes each closeable bean that it holds, also the pool of the first.
                    .withBean(DataSource.class, () -> new DelegatingDataSource(dataSource))
                    .withBean(RequestRoutes.class, () -> routes)
                    .withBean(ObjectMapper.class, () -> objectMapper)
                    .withBean(AuthMetrics.class, () -> metrics)
                    .run(server -> {
                        var filter = server.getBean(AuthRateLimitFilter.class);
                        for (long i = 0; i < configured.oauthAuthorization().capacity(); i++)
                            assertThat(authorize(filter, clientIp).getStatus()).isEqualTo(200);
                        assertThat(authorize(filter, clientIp).getStatus()).isEqualTo(429);
                    });
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM auth_rate_limit_bucket WHERE id = ?", Long.class, key))
                    .isEqualTo(1);
        } finally {
            jdbc.update("DELETE FROM auth_rate_limit_bucket WHERE id = ?", key);
        }
    }

    /** Not a configuration class, so the test context does not load it as its own. */
    @EnableConfigurationProperties(AuthRateLimitProperties.class)
    static class Limits {}

    private static MockHttpServletResponse authorize(AuthRateLimitFilter filter, String clientIp) throws Exception {
        var request = new MockHttpServletRequest("GET", "/api/mcp/oauth/authorize");
        request.setRemoteAddr(clientIp);
        var response = new MockHttpServletResponse();
        filter.doFilter(request, response, mock(FilterChain.class));
        return response;
    }
}
