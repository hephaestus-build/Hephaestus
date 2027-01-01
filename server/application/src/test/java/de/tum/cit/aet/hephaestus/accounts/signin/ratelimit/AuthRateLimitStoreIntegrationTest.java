package de.tum.cit.aet.hephaestus.accounts.signin.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.accounts.signin.metrics.AuthMetrics;
import de.tum.cit.aet.hephaestus.platform.web.RequestRoutes;
import de.tum.cit.aet.hephaestus.platform.web.ratelimit.BucketLimit;
import de.tum.cit.aet.hephaestus.platform.web.ratelimit.BucketResolver;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.UnboundEntryPoint;
import jakarta.servlet.FilterChain;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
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
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @UnboundEntryPoint
    @Test
    void shouldShareOneLimitAcrossReplicasThroughThePostgresStore() throws Exception {
        // The test profile turns the filter off; this test turns it on with a small budget for client approval.
        var properties = new AuthRateLimitProperties(
                true,
                new BucketLimit(2, Duration.ofHours(1)),
                configured.refresh(),
                configured.clientSession(),
                configured.deleteUser(),
                configured.export(),
                configured.conversationTurns(),
                configured.reviewRequest(),
                configured.syncTrigger(),
                configured.gitlabTokenValidation(),
                configured.mcpCall(),
                configured.publicUsage(),
                configured.browserReports(),
                configured.hostPairing(),
                configured.hostCodeEntry(),
                configured.hostSession(),
                configured.hostSubmission(),
                configured.hostReviewRead(),
                configured.openRequest(),
                configured.workRead(),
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

    private static MockHttpServletResponse authorize(AuthRateLimitFilter filter, String clientIp) throws Exception {
        var request = new MockHttpServletRequest("GET", "/api/mcp/oauth/authorize");
        request.setRemoteAddr(clientIp);
        var response = new MockHttpServletResponse();
        filter.doFilter(request, response, mock(FilterChain.class));
        return response;
    }
}
