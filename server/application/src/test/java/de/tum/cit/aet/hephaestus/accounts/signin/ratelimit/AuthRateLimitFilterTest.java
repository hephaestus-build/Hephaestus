package de.tum.cit.aet.hephaestus.accounts.signin.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import de.tum.cit.aet.hephaestus.accounts.signin.auth.AuthMetrics;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import de.tum.cit.aet.hephaestus.platform.web.ApiPath;
import de.tum.cit.aet.hephaestus.platform.web.RequestRoutes;
import de.tum.cit.aet.hephaestus.platform.web.ratelimit.BucketLimit;
import de.tum.cit.aet.hephaestus.platform.web.ratelimit.BucketResolver;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.ProductionRoutes;
import io.github.bucket4j.Bucket;
import io.github.bucket4j.BucketConfiguration;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.servlet.FilterChain;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.yaml.snakeyaml.Yaml;
import tools.jackson.databind.ObjectMapper;

/**
 * Unit tests for the rate-limit filter's endpoint matching, key derivation, and 429 contract.
 *
 * <p>Uses an in-JVM {@link BucketResolver} (a {@code ConcurrentHashMap} of local buckets) so the
 * key/limit logic is exercised without a database — the same seam the production code wires to a
 * Postgres ProxyManager.
 */
class AuthRateLimitFilterTest extends BaseUnitTest {

    // Bucket-key principals that must never reach a log line.
    private static final String ACCOUNT_CANARY = "8675309";
    private static final String IP_CANARY = "198.51.100.73";

    private static final RequestRoutes ROUTES = ProductionRoutes.create();

    private final Map<String, Bucket> store = new ConcurrentHashMap<>();
    private final Map<String, BucketConfiguration> capturedConfigs = new ConcurrentHashMap<>();

    private final BucketResolver resolver = (key, config) -> {
        capturedConfigs.put(key, config);
        return store.computeIfAbsent(
                key, k -> Bucket.builder().addLimit(config.getBandwidths()[0]).build());
    };

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final SimpleMeterRegistry meterRegistry = new SimpleMeterRegistry();
    private final AuthMetrics metrics = new AuthMetrics(meterRegistry);

    private AuthRateLimitFilter filter(AuthRateLimitProperties props) {
        return filter(props, resolver, metrics);
    }

    private AuthRateLimitFilter filter(AuthRateLimitProperties props, BucketResolver store, AuthMetrics counts) {
        return new AuthRateLimitFilter(props, store, ROUTES, objectMapper, counts);
    }

    /**
     * The generated API supplies the method and path, so a route change exercises the new address.
     * Keep the expected budgets independent of the filter. An operation that disappears, loses its
     * limit or starts sharing another operation's budget must change this contract explicitly.
     */
    @Test
    void shouldChargeExactlyThePublishedOperationsToTheirExpectedBuckets() throws Exception {
        Object yaml = new Yaml().load(Files.readString(Path.of("..", "openapi.yaml")));
        var paths = objectMapper.valueToTree(yaml).path("paths");
        var limited = filter(props());
        Map<String, String> charged = new HashMap<>();
        for (var path : paths.properties()) {
            String address = ApiPath.of(path.getKey().replaceAll("\\{[^}]+}", "probe"));
            for (var operation : path.getValue().properties()) {
                var id = operation.getValue().path("operationId");
                if (!id.isString()) continue;
                String method = operation.getKey().toUpperCase(Locale.ROOT);
                capturedConfigs.clear();
                var request = new MockHttpServletRequest(method, address);
                operation.getValue().path("requestBody").path("content").propertyNames().stream()
                        .findFirst()
                        .ifPresent(request::setContentType);
                limited.doFilter(request, new MockHttpServletResponse(), (req, res) -> {});
                for (String key : capturedConfigs.keySet()) {
                    String bucket = key.substring(0, key.indexOf(':'));
                    assertThat(charged.put(id.asString(), bucket))
                            .as("%s %s", method, address)
                            .isNull();
                }
            }
        }

        assertThat(charged)
                .containsExactlyInAnyOrderEntriesOf(Map.ofEntries(
                        Map.entry("getPasskeySignInOptions", "passkey-sign-in"),
                        Map.entry("lookupFirstAdmin", "provider-call"),
                        Map.entry("createOrganization", "provider-call"),
                        Map.entry("checkFigmaSelection", "provider-call"),
                        Map.entry("selectFigmaFiles", "provider-call"),
                        Map.entry("resolveWorkLink", "provider-call"),
                        Map.entry("startFigmaAccess", "provider-call"),
                        Map.entry("finishFigmaAccess", "provider-call"),
                        Map.entry("getFigmaFile", "provider-call"),
                        Map.entry("confirmFigmaFile", "provider-call"),
                        Map.entry("disconnectConnection", "provider-call"),
                        Map.entry("checkUnconfirmedAction", "provider-call"),
                        Map.entry("signInWithPasskey", "passkey-sign-in"),
                        Map.entry("registerPasskey", "passkey"),
                        Map.entry("updatePasskeyProtection", "passkey"),
                        Map.entry("recoverPasskeys", "passkey"),
                        Map.entry("createPasskeyRecoveryCodes", "passkey"),
                        Map.entry("getPasskeyRegistrationOptions", "passkey"),
                        Map.entry("verifyPasskey", "passkey"),
                        Map.entry("getPasskeyVerificationOptions", "passkey"),
                        Map.entry("removePasskey", "passkey"),
                        Map.entry("authorizeMcpClient", "oauth-authz"),
                        Map.entry("refuseMcpConsentRequest", "oauth-authz"),
                        Map.entry("approveMcpConsentRequest", "oauth-authz"),
                        Map.entry("exchangeMcpToken", "client-session"),
                        Map.entry("exchangeClientSignIn", "client-session"),
                        Map.entry("logoutClientSession", "client-session"),
                        Map.entry("refreshClientSession", "client-session"),
                        Map.entry("refresh", "refresh"),
                        Map.entry("deleteCurrentUser", "delete-user"),
                        Map.entry("requestDataExport", "export"),
                        Map.entry("downloadPersonDataDelivery", "export"),
                        Map.entry("submitConversationTurn", "conversation-turns"),
                        Map.entry("requestReview", "review-request"),
                        Map.entry("requestHostBoardReview", "review-request"),
                        Map.entry("triggerSyncJob", "sync-trigger"),
                        Map.entry("listGitLabGroups", "gitlab-token-validation"),
                        Map.entry("validateGitLabToken", "gitlab-token-validation"),
                        Map.entry("listGitLabProjects", "gitlab-token-validation"),
                        Map.entry("getPublicUsage", "public-usage"),
                        Map.entry("reportWebVitals", "browser-reports"),
                        Map.entry("reportBrowserFaults", "browser-reports"),
                        Map.entry("createHostPairing", "host-pairing"),
                        Map.entry("getHostPairing", "host-code-entry"),
                        Map.entry("approveHostPairing", "host-code-entry"),
                        Map.entry("refuseHostPairing", "host-code-entry"),
                        Map.entry("redeemHostPairing", "host-session"),
                        Map.entry("logoutHostSession", "host-session"),
                        Map.entry("refreshHostSession", "host-session"),
                        Map.entry("previewHostCapture", "host-submission"),
                        Map.entry("submitHostCapture", "host-submission"),
                        Map.entry("deleteHostCapture", "host-submission"),
                        Map.entry("listHostPractices", "host-review-read"),
                        Map.entry("listHostBoardReviews", "host-review-read"),
                        Map.entry("getHostBoardReview", "host-review-read"),
                        Map.entry("getBoardEvidence", "host-review-read"),
                        Map.entry("getOwnEvidence", "provider-call"),
                        Map.entry("callbackGet", "open-request"),
                        Map.entry("getProvenanceKeys", "open-request"),
                        Map.entry("getInstanceTools", "open-request"),
                        Map.entry("joinWorkspace", "open-request"),
                        Map.entry("listGlobalContributors", "open-request"),
                        Map.entry("listIdentityProviders", "open-request"),
                        Map.entry("previewWorkspaceJoin", "open-request"),
                        Map.entry("confirmEmailUnsubscribe", "open-request"),
                        Map.entry("unsubscribeEmail", "open-request"),
                        Map.entry("getLearningEntry", "work-read"),
                        Map.entry("createLearningEntry", "provider-call"),
                        Map.entry("saveLearningDraft", "provider-call"),
                        Map.entry("publishLearningDraft", "provider-call"),
                        Map.entry("useLearningVersion", "provider-call"),
                        Map.entry("getWorkHistory", "work-read"),
                        Map.entry("getItemEvaluationTrace", "work-read"),
                        Map.entry("listReviewItems", "work-read"),
                        Map.entry("listReviews", "work-read"),
                        Map.entry("listMyReviews", "work-read"),
                        Map.entry("getReview", "work-read"),
                        Map.entry("getReviewAnswers", "work-read"),
                        Map.entry("getReviewQuestions", "work-read"),
                        Map.entry("listChecksOfQuestion", "work-read"),
                        Map.entry("listOpenFindings", "work-read"),
                        Map.entry("getReviewComparison", "work-read"),
                        Map.entry("getReviewQueue", "work-read"),
                        Map.entry("resolveReviewContext", "work-read"),
                        Map.entry("getOwnFeedbackResponse", "work-read"),
                        Map.entry("replaceOwnFeedbackResponse", "work-read"),
                        Map.entry("clearOwnFeedbackResponse", "work-read"),
                        Map.entry("listReviewFeedback", "work-read"),
                        Map.entry("getFeedbackCard", "work-read"),
                        Map.entry("getFeedbackPlan", "work-read"),
                        Map.entry("getReviewFeedback", "work-read"),
                        Map.entry("getOwnPracticePageFeedback", "work-read"),
                        Map.entry("getOwnDeliveredWorkFeedback", "work-read"),
                        Map.entry("getPracticeWorkspaceOverview", "work-read"),
                        Map.entry("getPracticeWorkspaceTiles", "work-read"),
                        Map.entry("listOwnItemReviews", "work-read"),
                        Map.entry("listOwnGroupReviews", "work-read"),
                        Map.entry("getOwnPracticeProfileOverview", "work-read"),
                        Map.entry("listOwnReviews", "work-read"),
                        Map.entry("getOwnReview", "work-read"),
                        Map.entry("getOwnGroupStandings", "work-read"),
                        Map.entry("getOwnPracticeStandings", "work-read"),
                        Map.entry("listOwnChecks", "work-read"),
                        Map.entry("getMyEvaluationTrace", "work-read"),
                        Map.entry("resolveWorkAcrossWorkspaces", "work-read"),
                        Map.entry("listReviewChecks", "work-read"),
                        Map.entry("getLastChangeReview", "work-read"),
                        Map.entry("getReviewCheck", "work-read"),
                        Map.entry("listReviewProblems", "work-read"),
                        Map.entry("getReviewProblem", "work-read"),
                        Map.entry("getEvaluationTraceLineage", "work-read"),
                        Map.entry("listRunEvents", "work-read"),
                        Map.entry("getStep", "work-read"),
                        Map.entry("getEvidence", "work-read"),
                        Map.entry("listMyRunEvents", "work-read"),
                        Map.entry("getMyRunStep", "work-read"),
                        Map.entry("getMyRunPage", "work-read"),
                        Map.entry("getOwnItemEvaluationTrace", "work-read"),
                        Map.entry("getReviewEvaluationTrace", "work-read"),
                        Map.entry("getItemFacts", "provider-call"),
                        Map.entry("listWorkItems", "work-read"),
                        Map.entry("getWorkOverview", "work-read"),
                        Map.entry("getWorkCounts", "work-read"),
                        Map.entry("getWorkDurations", "work-read"),
                        Map.entry("getWorkItem", "provider-call"),
                        Map.entry("listGitHubPullRequests", "work-read"),
                        Map.entry("getGitHubPullRequest", "provider-call"),
                        Map.entry("listGitHubIssues", "work-read"),
                        Map.entry("getGitHubIssue", "provider-call"),
                        Map.entry("getGitHubInsights", "work-read"),
                        Map.entry("listGitLabMergeRequests", "work-read"),
                        Map.entry("getGitLabMergeRequest", "provider-call"),
                        Map.entry("listGitLabIssues", "work-read"),
                        Map.entry("getGitLabIssue", "provider-call"),
                        Map.entry("getGitLabInsights", "work-read"),
                        Map.entry("getOutlineComparison", "provider-call"),
                        Map.entry("getOutlineDocument", "provider-call"),
                        Map.entry("getOwnCheck", "provider-call"),
                        Map.entry("disputeReviewAnswer", "provider-call"),
                        Map.entry("decideReviewDispute", "provider-call"),
                        Map.entry("listTestCases", "provider-call"),
                        Map.entry("getPracticeComparison", "provider-call"),
                        Map.entry("getPracticeTrial", "provider-call"),
                        Map.entry("listEvaluationTraceCalls", "provider-call"),
                        Map.entry("getEvaluationTraceCall", "provider-call"),
                        Map.entry("listFigJamBoards", "provider-call"),
                        Map.entry("getFigJamBoard", "provider-call"),
                        Map.entry("listSlackThreads", "provider-call"),
                        Map.entry("getSlackThread", "provider-call"),
                        Map.entry("listSlackThreadMessages", "provider-call"),
                        Map.entry("listReadableSlackChannels", "provider-call"),
                        Map.entry("listSlackChannelMembers", "provider-call"),
                        Map.entry("listSlackMemberships", "provider-call"),
                        Map.entry("getSlackInsights", "provider-call"),
                        Map.entry("adminCheckRelease", "provider-call"),
                        Map.entry("adminCreateLoginProvider", "provider-call"),
                        Map.entry("adminSendTestEmail", "provider-call"),
                        Map.entry("claimGitHubInstallation", "provider-call"),
                        Map.entry("createWorkspace", "provider-call"),
                        Map.entry("checkConnection", "provider-call"),
                        Map.entry("createConnection", "provider-call"),
                        Map.entry("continueStartedSetup", "provider-call"),
                        Map.entry("getConnectionMembers", "provider-call"),
                        Map.entry("updateConnectionMembers", "provider-call"),
                        Map.entry("listFigmaFiles", "provider-call"),
                        Map.entry("listAvailableConnectionCollections", "provider-call"),
                        Map.entry("listAvailableConnectionChannels", "provider-call"),
                        Map.entry("includeConnectionChannels", "provider-call"),
                        Map.entry("purgeWorkspace", "provider-call"),
                        Map.entry("includeConnectionCollections", "provider-call"),
                        Map.entry("updateConnectionCollection", "provider-call"),
                        Map.entry("listAvailableConnectionRepositories", "provider-call"),
                        Map.entry("includeConnectionRepositories", "provider-call"),
                        Map.entry("listAvailableConnectionProjects", "provider-call"),
                        Map.entry("includeConnectionProjects", "provider-call"),
                        Map.entry("updateConnectionProject", "provider-call"),
                        Map.entry("replaceConnectionToken", "provider-call"),
                        Map.entry("adminCreateLlmModel", "model-check"),
                        Map.entry("adminProbeLlmConnection", "model-check"),
                        Map.entry("adminProbeLlmConnectionDraft", "model-check"),
                        Map.entry("adminProbeLlmModelCapabilities", "model-check"),
                        Map.entry("adminUpdateLlmConnection", "model-check"),
                        Map.entry("adminUpdateLlmModel", "model-check"),
                        Map.entry("workspaceCreateLlmModel", "model-check"),
                        Map.entry("workspaceProbeLlmConnection", "model-check"),
                        Map.entry("workspaceProbeLlmModelCapabilities", "model-check"),
                        Map.entry("workspaceUpdateLlmConnection", "model-check"),
                        Map.entry("workspaceUpdateLlmModel", "model-check"),
                        Map.entry("savePracticeDraft", "start-work"),
                        Map.entry("startPracticeTrial", "start-work"),
                        Map.entry("calibrationEdit", "start-work"),
                        Map.entry("calibrationSetting", "start-work"),
                        Map.entry("calibrationAdopt", "start-work"),
                        Map.entry("calibrationTryVersion", "start-work"),
                        Map.entry("calibrationOpen", "start-work"),
                        Map.entry("calibrationSteer", "start-work"),
                        Map.entry("calibrationResume", "start-work"),
                        Map.entry("runWorkflowTests", "start-work"),
                        Map.entry("saveTestCase", "start-work"),
                        Map.entry("deleteTestCase", "start-work"),
                        Map.entry("setTestCaseExpectation", "start-work"),
                        Map.entry("repeatMyCheck", "review-request"),
                        Map.entry("editTestCaseNote", "start-work"),
                        Map.entry("planPracticeComparison", "start-work"),
                        Map.entry("startPracticeComparison", "start-work"),
                        Map.entry("adminExportAuthEvents", "file-export"),
                        Map.entry("downloadPracticeFiles", "file-export"),
                        Map.entry("createReviewBatch", "start-work"),
                        Map.entry("createReviewSchedule", "start-work"),
                        Map.entry("updateReviewSchedule", "start-work")));
    }

    // Spring Security and the MCP transport register these routes outside the generated API.
    @ParameterizedTest
    @CsvSource({
        "GET, /api/oauth2/authorization/github, open-request",
        "GET, /api/login/oauth2/code/github, open-request",
        "POST, /api/login/oauth2/code/github, open-request",
        "POST, /api/workspaces/demo/mcp, mcp-call"
    })
    void shouldLimitProtocolRequests(String method, String path, String bucket) throws Exception {
        var request = new MockHttpServletRequest(method, path);
        filter(props()).doFilter(request, new MockHttpServletResponse(), (req, res) -> {});
        assertThat(capturedConfigs.keySet()).containsExactly(bucket + ":ip:" + request.getRemoteAddr());
    }

    // B3: an editor host has no credential when it asks to pair, so its budget is the client address's
    @Test
    void shouldLimitHostPairingRequestsByClientAddress() throws Exception {
        var limited = filter(props());
        var request = new MockHttpServletRequest("POST", "/api/host/pairings");
        request.setRemoteAddr("192.0.2.1");
        for (int i = 0; i < 2; i++) {
            var allowed = new MockHttpServletResponse();
            limited.doFilter(request, allowed, mock(FilterChain.class));
            assertThat(allowed.getStatus()).isEqualTo(200);
        }
        var blocked = new MockHttpServletResponse();
        limited.doFilter(request, blocked, mock(FilterChain.class));

        assertThat(blocked.getStatus()).isEqualTo(429);
        assertThat(blocked.getHeader("Retry-After")).isNotBlank();
        assertThat(store).containsOnlyKeys("host-pairing:ip:192.0.2.1");
        request.setRemoteAddr("192.0.2.2");
        var independent = new MockHttpServletResponse();
        limited.doFilter(request, independent, mock(FilterChain.class));
        assertThat(independent.getStatus()).isEqualTo(200);
    }

    // B3: one IPv6 client holds its whole /64, so its addresses share one budget; an IPv4 address keeps its own
    @Test
    void shouldKeyAnIpv6PairingClientByItsNetwork() throws Exception {
        var limited = filter(props());
        for (String address : List.of("2001:db8:1:2::1", "2001:db8:1:2:ffff::9")) {
            var request = new MockHttpServletRequest("POST", "/api/host/pairings");
            request.setRemoteAddr(address);
            limited.doFilter(request, new MockHttpServletResponse(), mock(FilterChain.class));
        }
        var other = new MockHttpServletRequest("POST", "/api/host/pairings");
        other.setRemoteAddr("2001:db8:1:3::1");
        limited.doFilter(other, new MockHttpServletResponse(), mock(FilterChain.class));

        assertThat(store)
                .containsOnlyKeys("host-pairing:ip:20010db800010002::/64", "host-pairing:ip:20010db800010003::/64");
        assertThat(AuthRateLimitFilter.network("192.0.2.1")).isEqualTo("192.0.2.1");
    }

    // D13: a host's redemption, refresh and logout have their own budget, keyed like the pairing request
    @ParameterizedTest
    @CsvSource({
        "/api/host/pairings/7c9e6679-7425-40de-944b-e07fc1f90ae7/session",
        "/api/host/session/refresh",
        "/api/host/session/logout"
    })
    void shouldKeyTheHostSessionDoorsByNetworkInTheirOwnBucket(String path) throws Exception {
        var limited = filter(props());
        var request = new MockHttpServletRequest("POST", path);
        request.setRemoteAddr("2001:db8:1:2::1");

        limited.doFilter(request, new MockHttpServletResponse(), mock(FilterChain.class));

        assertThat(store).containsOnlyKeys("host-session:ip:20010db800010002::/64");
    }

    // P5: the request page, the approval and the refusal share one budget per account
    @ParameterizedTest
    @CsvSource({
        "GET, /api/user/host-pairings/7c9e6679-7425-40de-944b-e07fc1f90ae7",
        "HEAD, /api/user/host-pairings/7c9e6679-7425-40de-944b-e07fc1f90ae7",
        "POST, /api/user/host-pairings/7c9e6679-7425-40de-944b-e07fc1f90ae7/refusal",
        "POST, /api/user/host-pairings/7c9e6679-7425-40de-944b-e07fc1f90ae7/approval"
    })
    void shouldLimitThePairingPageByAccount(String method, String path) throws Exception {
        authenticateAs(ACCOUNT_CANARY);
        var request = new MockHttpServletRequest(method, path);

        filter(props()).doFilter(request, new MockHttpServletResponse(), mock(FilterChain.class));

        assertThat(store).containsOnlyKeys("host-code-entry:acct:" + ACCOUNT_CANARY);
    }

    // Spring answers HEAD with the handler of GET, so a HEAD costs the same reads.
    @ParameterizedTest
    @CsvSource({
        "GET, /api/workspaces/demo/host/boards/7c9e6679-7425-40de-944b-e07fc1f90ae7/reviews",
        "HEAD, /api/workspaces/demo/host/boards/7c9e6679-7425-40de-944b-e07fc1f90ae7/reviews",
        "GET, /api/workspaces/demo/host/boards/7c9e6679-7425-40de-944b-e07fc1f90ae7/reviews/1b9d6bcd-bbfd-4b2d-9b5d-ab8dfbbd4bed",
        "HEAD, /api/workspaces/demo/host/boards/7c9e6679-7425-40de-944b-e07fc1f90ae7/reviews/1b9d6bcd-bbfd-4b2d-9b5d-ab8dfbbd4bed",
        "GET, /api/workspaces/demo/host/practices"
    })
    void shouldLimitTheReadsOfAnEditorHostByAccount(String method, String path) throws Exception {
        authenticateAs(ACCOUNT_CANARY);

        filter(props())
                .doFilter(
                        new MockHttpServletRequest(method, path),
                        new MockHttpServletResponse(),
                        mock(FilterChain.class));

        assertThat(store).containsOnlyKeys("host-review-read:acct:" + ACCOUNT_CANARY);
    }

    // Both pairing limits refuse while the bucket store cannot answer, unlike the sign-in limits
    @ParameterizedTest
    @CsvSource({
        "POST, /api/host/pairings",
        "GET, /api/user/host-pairings/7c9e6679-7425-40de-944b-e07fc1f90ae7",
        "HEAD, /api/user/host-pairings/7c9e6679-7425-40de-944b-e07fc1f90ae7"
    })
    void shouldRefuseAPairingRequestWhenTheStoreFails(String method, String path) throws Exception {
        BucketResolver failing = (key, config) -> {
            throw new IllegalStateException("store down");
        };
        var limited = filter(props(), failing, metrics);
        FilterChain chain = mock(FilterChain.class);
        var response = new MockHttpServletResponse();

        limited.doFilter(new MockHttpServletRequest(method, path), response, chain);

        assertThat(response.getStatus()).isEqualTo(503);
        verify(chain, never()).doFilter(any(), any());
    }

    @Test
    void signInBudgetsAreSeparateForTheSameNetworkOnTwoHosts() throws Exception {
        var limited = filter(props(new BucketLimit(1, Duration.ofMinutes(1))));
        for (long id : List.of(1L, 2L)) {
            new OrganizationContext(id, "school" + id + ".example.test", id == 1)
                    .bind()
                    .call(() -> {
                        for (int expected : List.of(200, 429)) {
                            var response = new MockHttpServletResponse();
                            limited.doFilter(
                                    new MockHttpServletRequest("GET", "/api/mcp/oauth/authorize"),
                                    response,
                                    mock(FilterChain.class));
                            assertThat(response.getStatus()).isEqualTo(expected);
                        }
                        return null;
                    });
        }
        assertThat(store).containsOnlyKeys("org:1:oauth-authz:ip:127.0.0.1", "org:2:oauth-authz:ip:127.0.0.1");
    }

    @Test
    void shouldChargeAPublicUsageReadToItsOwnBudget() throws Exception {
        var limited = filter(props());
        limited.doFilter(
                new MockHttpServletRequest("GET", "/api/public/usage"),
                new MockHttpServletResponse(),
                mock(FilterChain.class));
        assertThat(store).containsOnlyKeys("public-usage:ip:127.0.0.1");
    }

    @Test
    void shouldChargeBothPasskeySignInStepsToOneNetworkWithoutSpendingProviderRequests() throws Exception {
        var limited = filter(props());
        authenticateAs("42");
        for (String path : List.of("/api/auth/passkey/options", "/api/auth/passkey")) {
            var request = new MockHttpServletRequest("POST", path);
            request.setRemoteAddr("2001:db8:1:2::1");
            limited.doFilter(request, new MockHttpServletResponse(), mock(FilterChain.class));
        }
        assertThat(store).containsOnlyKeys("passkey-sign-in:ip:20010db800010002::/64");
    }

    // One address can stand for a lecture hall, and a page that anyone opens must load while the store is down
    @Test
    void shouldLimitAnOpenRequestByNetworkAndLetItPassWhenTheStoreFails() throws Throwable {
        List<Integer> statuses = new ArrayList<>();
        List<ILoggingEvent> warnings = rateLimitWarnings(() -> {
            for (String address : List.of("2001:db8:1:2::1", "2001:db8:1:2::2", "2001:db8:1:2::3")) {
                var request = new MockHttpServletRequest("GET", "/api/identity-providers");
                request.setRemoteAddr(address);
                var response = new MockHttpServletResponse();
                filter(props()).doFilter(request, response, mock(FilterChain.class));
                statuses.add(response.getStatus());
            }
        });
        assertThat(statuses).containsExactly(200, 200, 429);
        assertThat(store).containsOnlyKeys("open-request:ip:20010db800010002::/64");
        assertThat(blockedCount("open-request")).isEqualTo(1);
        assertThat(warnings).isEmpty();

        BucketResolver failing = (key, config) -> {
            throw new IllegalStateException("store down");
        };
        var response = new MockHttpServletResponse();
        var chain = mock(FilterChain.class);
        filter(props(), failing, metrics)
                .doFilter(new MockHttpServletRequest("GET", "/api/identity-providers"), response, chain);
        verify(chain).doFilter(any(), any());
    }

    @Test
    void shouldNotChargeASignedInOpenRequestToTheBudgetOfTheAddress() throws Exception {
        authenticateAs("42");
        filter(props())
                .doFilter(
                        new MockHttpServletRequest("GET", "/api/identity-providers"),
                        new MockHttpServletResponse(),
                        mock(FilterChain.class));
        assertThat(store).containsOnlyKeys("open-request:acct:42");
    }

    // Asking for a review is the same act from the app and from an editor host
    @Test
    void shouldSpendOneReviewBudgetFromTheAppAndFromAnEditorHost() throws Exception {
        authenticateAs("42");
        for (String path :
                List.of("/api/workspaces/demo/practices/review-requests", "/api/workspaces/demo/host/reviews")) {
            store.clear();
            filter(props())
                    .doFilter(
                            new MockHttpServletRequest("POST", path),
                            new MockHttpServletResponse(),
                            mock(FilterChain.class));
            assertThat(store).as(path).containsOnlyKeys("review-request:acct:42");
        }
    }

    private double blockedCount(String bucket) {
        var counter = meterRegistry
                .find("auth.ratelimit.blocked")
                .tag("bucket", bucket)
                .counter();
        return counter == null ? 0d : counter.count();
    }

    private static AuthRateLimitProperties props(BucketLimit... overrides) {
        // Defaults from the spec; tests override the oauth-authz limit via the first vararg.
        return props(
                overrides.length > 0 ? overrides[0] : new BucketLimit(20, Duration.ofMinutes(1)),
                new BucketLimit(30, Duration.ofMinutes(1)));
    }

    private static AuthRateLimitProperties props(BucketLimit oauthAuthorization, BucketLimit clientSession) {
        return new AuthRateLimitProperties(
                true,
                oauthAuthorization,
                new BucketLimit(60, Duration.ofMinutes(1)),
                clientSession,
                new BucketLimit(3, Duration.ofHours(1)),
                new BucketLimit(10, Duration.ofHours(1)),
                new BucketLimit(20, Duration.ofMinutes(10)),
                new BucketLimit(10, Duration.ofHours(1)),
                new BucketLimit(10, Duration.ofHours(1)),
                new BucketLimit(30, Duration.ofMinutes(10)),
                new BucketLimit(120, Duration.ofMinutes(1)),
                new BucketLimit(60, Duration.ofMinutes(1)),
                new BucketLimit(2, Duration.ofMinutes(1)),
                new BucketLimit(2, Duration.ofMinutes(1)),
                new BucketLimit(2, Duration.ofMinutes(1)),
                new BucketLimit(2, Duration.ofMinutes(1)),
                new BucketLimit(2, Duration.ofMinutes(1)),
                new BucketLimit(2, Duration.ofMinutes(1)),
                new BucketLimit(2, Duration.ofMinutes(1)),
                new BucketLimit(2, Duration.ofMinutes(1)),
                new BucketLimit(2, Duration.ofMinutes(1)),
                new BucketLimit(2, Duration.ofMinutes(1)),
                new BucketLimit(2, Duration.ofMinutes(1)),
                new BucketLimit(2, Duration.ofMinutes(1)));
    }

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    private static void authenticateAs(String subject) {
        Jwt jwt = Jwt.withTokenValue("token")
                .header("alg", "ES256")
                .subject(subject)
                .claim("roles", List.of("app_admin"))
                .build();
        AbstractAuthenticationToken auth = new JwtAuthenticationToken(jwt);
        auth.setAuthenticated(true);
        SecurityContextHolder.getContext().setAuthentication(auth);
    }

    @Test
    void nonMatchingPathPassesThrough() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/workspaces");
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter(props()).doFilter(request, response, chain);

        verify(chain, times(1)).doFilter(request, response);
        assertThat(store).isEmpty();
    }

    @Test
    void disabledFilterPassesThroughWithoutTouchingBuckets() throws Exception {
        AuthRateLimitProperties disabled = new AuthRateLimitProperties(
                false,
                new BucketLimit(1, Duration.ofMinutes(1)),
                new BucketLimit(1, Duration.ofMinutes(1)),
                new BucketLimit(1, Duration.ofMinutes(1)),
                new BucketLimit(1, Duration.ofHours(1)),
                new BucketLimit(1, Duration.ofHours(1)),
                new BucketLimit(1, Duration.ofHours(1)),
                new BucketLimit(1, Duration.ofHours(1)),
                new BucketLimit(1, Duration.ofHours(1)),
                new BucketLimit(1, Duration.ofHours(1)),
                new BucketLimit(1, Duration.ofMinutes(1)),
                new BucketLimit(60, Duration.ofMinutes(1)),
                new BucketLimit(1, Duration.ofMinutes(1)),
                new BucketLimit(1, Duration.ofMinutes(1)),
                new BucketLimit(1, Duration.ofMinutes(1)),
                new BucketLimit(1, Duration.ofMinutes(1)),
                new BucketLimit(1, Duration.ofMinutes(1)),
                new BucketLimit(1, Duration.ofMinutes(1)),
                new BucketLimit(1, Duration.ofMinutes(1)),
                new BucketLimit(1, Duration.ofMinutes(1)),
                new BucketLimit(1, Duration.ofMinutes(1)),
                new BucketLimit(1, Duration.ofMinutes(1)),
                new BucketLimit(1, Duration.ofMinutes(1)),
                new BucketLimit(1, Duration.ofMinutes(1)));
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/auth/refresh");
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter(disabled).doFilter(request, response, chain);
        filter(disabled).doFilter(request, response, chain);

        verify(chain, times(2)).doFilter(request, response);
        assertThat(store).isEmpty();
    }

    @Test
    void shouldCapPageReportsPerReaderAndLetThemPassWhenTheBackendFails() throws Exception {
        FilterChain chain = mock(FilterChain.class);
        authenticateAs("reader");
        for (int i = 0; i < 2; i++) {
            filter(props())
                    .doFilter(
                            new MockHttpServletRequest("POST", "/api/web-vitals"),
                            new MockHttpServletResponse(),
                            chain);
        }
        MockHttpServletResponse blocked = new MockHttpServletResponse();
        filter(props()).doFilter(new MockHttpServletRequest("POST", "/api/web-vitals"), blocked, chain);

        assertThat(blocked.getStatus()).isEqualTo(429);
        assertThat(store).containsOnlyKeys("browser-reports:acct:reader");
        assertThat(blockedCount("browser-reports")).isEqualTo(1);

        MockHttpServletResponse unavailable = new MockHttpServletResponse();
        filter(
                        props(),
                        (key, config) -> {
                            throw new IllegalStateException("store unreachable");
                        },
                        metrics)
                .doFilter(new MockHttpServletRequest("POST", "/api/web-vitals"), unavailable, chain);
        assertThat(unavailable.getStatus()).isEqualTo(200);
        verify(chain, times(3)).doFilter(any(), any());
    }

    @Test
    void shouldNameTheRequestInTheProblemOfARefusal() throws Exception {
        AuthRateLimitFilter filter = filter(props(new BucketLimit(1, Duration.ofMinutes(1))));
        MockHttpServletResponse refused = new MockHttpServletResponse();
        for (MockHttpServletResponse response : List.of(new MockHttpServletResponse(), refused)) {
            response.setHeader("X-Request-Id", "4bf92f3577b34da6a3ce929d0e0e4736");
            filter.doFilter(
                    new MockHttpServletRequest("GET", "/api/mcp/oauth/authorize"), response, mock(FilterChain.class));
        }

        assertThat(refused.getStatus()).isEqualTo(429);
        // The test's plain mapper nests a problem's properties; the application's writes them at the top.
        assertThat(refused.getContentAsString()).contains("\"requestId\":\"4bf92f3577b34da6a3ce929d0e0e4736\"");
    }

    @Test
    void shouldShareTheBrowserReportBudgetOfAnAnonymousReaderByIpAndCountRefusalsWithoutLogging() throws Throwable {
        FilterChain chain = mock(FilterChain.class);
        List<Integer> statuses = new ArrayList<>();
        List<ILoggingEvent> warnings = rateLimitWarnings(() -> {
            for (String path :
                    List.of("/api/web-vitals", "/api/browser-faults", "/api/browser-faults", "/api/browser-faults")) {
                MockHttpServletRequest request = new MockHttpServletRequest("POST", path);
                request.setRemoteAddr("198.51.100.9");
                MockHttpServletResponse response = new MockHttpServletResponse();
                filter(props()).doFilter(request, response, chain);
                statuses.add(response.getStatus());
            }
        });

        assertThat(statuses).containsExactly(200, 200, 429, 429);
        assertThat(store).containsOnlyKeys("browser-reports:ip:198.51.100.9");
        assertThat(blockedCount("browser-reports")).isEqualTo(2);
        assertThat(warnings).isEmpty();
    }

    @Test
    void shouldCapInstalledClientSessionPostsPerIpWhenTheBudgetIsSpent() throws Exception {
        AuthRateLimitFilter filter =
                filter(props(new BucketLimit(20, Duration.ofMinutes(1)), new BucketLimit(2, Duration.ofMinutes(1))));
        FilterChain chain = mock(FilterChain.class);
        for (String path : List.of("/api/auth/client/token", "/api/auth/client/refresh")) {
            MockHttpServletRequest request = new MockHttpServletRequest("POST", path);
            request.setRemoteAddr("198.51.100.7");
            filter.doFilter(request, new MockHttpServletResponse(), chain);
        }
        MockHttpServletRequest third = new MockHttpServletRequest("POST", "/api/auth/client/logout");
        third.setRemoteAddr("198.51.100.7");
        MockHttpServletResponse blocked = new MockHttpServletResponse();
        filter.doFilter(third, blocked, chain);

        assertThat(blocked.getStatus()).isEqualTo(429);
        assertThat(store).containsKey("client-session:ip:198.51.100.7");

        MockHttpServletRequest discovery = new MockHttpServletRequest("GET", "/api/auth/client/configuration");
        discovery.setRemoteAddr("198.51.100.7");
        MockHttpServletResponse passed = new MockHttpServletResponse();
        filter.doFilter(discovery, passed, chain);
        assertThat(passed.getStatus()).isEqualTo(200);
    }

    @Test
    void oauthAuthorizationIsKeyedByClientIpAndCapped() throws Exception {
        // capacity 2 to keep the test fast
        AuthRateLimitProperties p = props(new BucketLimit(2, Duration.ofMinutes(1)));
        AuthRateLimitFilter f = filter(p);

        for (int i = 0; i < 2; i++) {
            MockHttpServletRequest req = new MockHttpServletRequest("GET", "/api/mcp/oauth/authorize");
            req.setRemoteAddr("203.0.113.7");
            MockHttpServletResponse res = new MockHttpServletResponse();
            FilterChain chain = mock(FilterChain.class);
            f.doFilter(req, res, chain);
            verify(chain, times(1)).doFilter(req, res);
            assertThat(res.getStatus()).isEqualTo(HttpStatus.OK.value());
        }

        // third request from the same IP is rejected
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/api/mcp/oauth/authorize");
        req.setRemoteAddr("203.0.113.7");
        MockHttpServletResponse res = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);
        f.doFilter(req, res, chain);

        verify(chain, never()).doFilter(req, res);
        assertThat(res.getStatus()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS.value());
        assertThat(res.getContentType()).isEqualTo(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        assertThat(res.getHeader(HttpHeaders.RETRY_AFTER)).isNotNull();
        assertThat(Long.parseLong(res.getHeader(HttpHeaders.RETRY_AFTER))).isGreaterThanOrEqualTo(1);
        assertThat(res.getContentAsString()).contains("Too many requests").contains("retryAfterSeconds");
        assertThat(store).containsOnlyKeys("oauth-authz:ip:203.0.113.7");
        // the 429 path increments the rate-limit metric, tagged by the bucket namespace
        assertThat(blockedCount("oauth-authz")).isEqualTo(1d);
        assertThat(blockedCount("refresh")).isEqualTo(0d);
    }

    @Test
    void differentIpsGetIndependentOauthBuckets() throws Exception {
        AuthRateLimitProperties p = props(new BucketLimit(1, Duration.ofMinutes(1)));
        AuthRateLimitFilter f = filter(p);

        MockHttpServletRequest a = new MockHttpServletRequest("GET", "/api/mcp/oauth/authorize");
        a.setRemoteAddr("198.51.100.1");
        MockHttpServletResponse ra = new MockHttpServletResponse();
        FilterChain ca = mock(FilterChain.class);
        f.doFilter(a, ra, ca);

        MockHttpServletRequest b = new MockHttpServletRequest("GET", "/api/mcp/oauth/authorize");
        b.setRemoteAddr("198.51.100.2");
        MockHttpServletResponse rb = new MockHttpServletResponse();
        FilterChain cb = mock(FilterChain.class);
        f.doFilter(b, rb, cb);

        verify(ca, times(1)).doFilter(a, ra);
        verify(cb, times(1)).doFilter(b, rb);
        assertThat(store).containsOnlyKeys("oauth-authz:ip:198.51.100.1", "oauth-authz:ip:198.51.100.2");
    }

    @Test
    void refreshIsKeyedByAccountSubjectWhenAuthenticated() throws Exception {
        authenticateAs("4242");
        AuthRateLimitFilter f = filter(props());

        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api/auth/refresh");
        MockHttpServletResponse res = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);
        f.doFilter(req, res, chain);

        verify(chain, times(1)).doFilter(req, res);
        assertThat(store).containsOnlyKeys("refresh:acct:4242");
        // verify the configured limit (60/min) reached the resolver for this endpoint
        var config = capturedConfigs.get("refresh:acct:4242");
        assertThat(config).isNotNull();
        assertThat(config.getBandwidths()[0].getCapacity()).isEqualTo(60);
    }

    @Test
    void refreshFallsBackToIpWhenUnauthenticated() throws Exception {
        AuthRateLimitFilter f = filter(props());

        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api/auth/refresh");
        req.setRemoteAddr("192.0.2.55");
        MockHttpServletResponse res = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);
        f.doFilter(req, res, chain);

        verify(chain, times(1)).doFilter(req, res);
        assertThat(store).containsOnlyKeys("refresh:ip:192.0.2.55");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "/api/workspaces/demo/conversation/turns",
                "/api/workspaces/demo/practices/review-requests",
                "/api/workspaces/demo/connections/7/sync/jobs",
                "/api/workspaces/gitlab/token-validation",
                "/api/workspaces/gitlab/groups",
                "/api/workspaces/gitlab/projects"
            })
    void expensiveEndpointsUseAccountBuckets(String path) throws Exception {
        authenticateAs("42");
        MockHttpServletRequest request = new MockHttpServletRequest("POST", path);
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter(props()).doFilter(request, response, chain);

        verify(chain).doFilter(request, response);
        assertThat(store.keySet()).singleElement().asString().endsWith(":acct:42");
    }

    @Test
    void gitLabTokenChecksShareOneBucketPerAccount() throws Exception {
        authenticateAs("42");
        AuthRateLimitFilter f = filter(props());

        for (String path : List.of(
                "/api/workspaces/gitlab/token-validation",
                "/api/workspaces/gitlab/groups",
                "/api/workspaces/gitlab/projects")) {
            f.doFilter(
                    new MockHttpServletRequest("POST", path), new MockHttpServletResponse(), mock(FilterChain.class));
        }

        assertThat(store).containsOnlyKeys("gitlab-token-validation:acct:42");
    }

    @Test
    void deleteUserUsesThreePerHourBudgetKeyedByAccount() throws Exception {
        authenticateAs("7");
        // use the spec default (3/hour) — exhaust then assert 429
        AuthRateLimitFilter f = filter(props());

        for (int i = 0; i < 3; i++) {
            MockHttpServletResponse res = new MockHttpServletResponse();
            FilterChain chain = mock(FilterChain.class);
            f.doFilter(new MockHttpServletRequest("DELETE", "/api/user"), res, chain);
            assertThat(res.getStatus()).isEqualTo(HttpStatus.OK.value());
        }

        MockHttpServletResponse blocked = new MockHttpServletResponse();
        FilterChain blockedChain = mock(FilterChain.class);
        f.doFilter(new MockHttpServletRequest("DELETE", "/api/user"), blocked, blockedChain);

        verify(blockedChain, never()).doFilter(any(), any());
        assertThat(blocked.getStatus()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS.value());
        assertThat(store).containsOnlyKeys("delete-user:acct:7");
        var config = capturedConfigs.get("delete-user:acct:7");
        assertThat(config).isNotNull();
        assertThat(config.getBandwidths()[0].getCapacity()).isEqualTo(3);
    }

    @Test
    void webhookAndActuatorPathsAreNeverRateLimited() throws Exception {
        AuthRateLimitFilter f = filter(props());

        for (String path : new String[] {"/webhooks/github", "/actuator/health"}) {
            MockHttpServletRequest req = new MockHttpServletRequest("POST", path);
            MockHttpServletResponse res = new MockHttpServletResponse();
            FilterChain chain = mock(FilterChain.class);
            f.doFilter(req, res, chain);
            verify(chain, times(1)).doFilter(req, res);
        }
        assertThat(store).isEmpty();
    }

    @Test
    void xffIsIgnoredClientIpAlwaysFromRemoteAddr() throws Exception {
        // The filter never parses X-Forwarded-For: under forward-headers-strategy=native the
        // RemoteIpValve validates the proxy chain upstream and rewrites getRemoteAddr() to the real
        // client. So neither a single spoofed XFF value nor a multi-hop "evil1, evil2, fake" chain
        // can influence the bucket key — getRemoteAddr() is authoritative.
        AuthRateLimitFilter f = filter(props());

        MockHttpServletRequest single = new MockHttpServletRequest("GET", "/api/mcp/oauth/authorize");
        single.addHeader("X-Forwarded-For", "203.0.113.7");
        single.setRemoteAddr("10.0.0.1");
        f.doFilter(single, new MockHttpServletResponse(), mock(FilterChain.class));

        MockHttpServletRequest multiHop = new MockHttpServletRequest("GET", "/api/mcp/oauth/authorize");
        multiHop.addHeader("X-Forwarded-For", "1.1.1.1, 2.2.2.2, 203.0.113.50");
        multiHop.setRemoteAddr("10.0.0.2");
        f.doFilter(multiHop, new MockHttpServletResponse(), mock(FilterChain.class));

        assertThat(store).containsOnlyKeys("oauth-authz:ip:10.0.0.1", "oauth-authz:ip:10.0.0.2");
    }

    @Test
    void spoofedXffCannotMintUnlimitedBucketsAcrossRequests() throws Exception {
        // capacity 1: an attacker rotating the XFF value across requests must still collapse into
        // the
        // SAME bucket (keyed by the unforgeable remote address) and get 429 on the second attempt.
        AuthRateLimitFilter f = filter(props(new BucketLimit(1, Duration.ofMinutes(1))));

        MockHttpServletRequest first = new MockHttpServletRequest("GET", "/api/mcp/oauth/authorize");
        first.addHeader("X-Forwarded-For", "9.9.9.1, 203.0.113.50");
        first.setRemoteAddr("10.0.0.1");
        MockHttpServletResponse firstRes = new MockHttpServletResponse();
        FilterChain firstChain = mock(FilterChain.class);
        f.doFilter(first, firstRes, firstChain);
        verify(firstChain, times(1)).doFilter(first, firstRes);

        MockHttpServletRequest second = new MockHttpServletRequest("GET", "/api/mcp/oauth/authorize");
        second.addHeader("X-Forwarded-For", "9.9.9.2, 203.0.113.50"); // rotated spoof, same socket peer
        second.setRemoteAddr("10.0.0.1");
        MockHttpServletResponse secondRes = new MockHttpServletResponse();
        FilterChain secondChain = mock(FilterChain.class);
        f.doFilter(second, secondRes, secondChain);

        verify(secondChain, never()).doFilter(second, secondRes);
        assertThat(secondRes.getStatus()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS.value());
        assertThat(store).containsOnlyKeys("oauth-authz:ip:10.0.0.1");
    }

    @Test
    void failsOpenAndRecordsMetricWhenBucketBackendThrows() throws Exception {
        BucketResolver throwing = (key, config) -> {
            throw new RuntimeException("bucket store down");
        };
        AuthMetrics mockMetrics = mock(AuthMetrics.class);
        AuthRateLimitFilter f = filter(props(), throwing, mockMetrics);

        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/api/mcp/oauth/authorize");
        req.setRemoteAddr("203.0.113.7");
        MockHttpServletResponse res = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);
        f.doFilter(req, res, chain);

        verify(chain, times(1)).doFilter(req, res);
        assertThat(res.getStatus()).isEqualTo(HttpStatus.OK.value());
        verify(mockMetrics, times(1)).recordRateLimitBackendError();
    }

    @ParameterizedTest
    @CsvSource({"POST,/api/workspaces/demo/conversation/turns", "GET,/api/public/usage"})
    void costlyRequestFailsClosedWhenBucketBackendThrows(String method, String path) throws Exception {
        if (!path.startsWith("/api/public/")) authenticateAs("42");
        BucketResolver throwing = (key, config) -> {
            throw new RuntimeException("bucket store down");
        };
        AuthRateLimitFilter f = filter(props(), throwing, metrics);
        MockHttpServletRequest request = new MockHttpServletRequest(method, path);
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        f.doFilter(request, response, chain);

        verify(chain, never()).doFilter(request, response);
        assertThat(response.getStatus()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE.value());
    }

    @Test
    void shouldLogOnlyTheEndpointAndRetryWhenAnAccountOrIpBucketIsExhausted() throws Throwable {
        AuthRateLimitFilter f = filter(props(new BucketLimit(1, Duration.ofMinutes(1))));
        MockHttpServletResponse accountBlocked = new MockHttpServletResponse();
        MockHttpServletResponse ipBlocked = new MockHttpServletResponse();

        List<ILoggingEvent> warnings = rateLimitWarnings(() -> {
            authenticateAs(ACCOUNT_CANARY);
            for (int i = 0; i < 3; i++) {
                f.doFilter(
                        new MockHttpServletRequest("DELETE", "/api/user"),
                        new MockHttpServletResponse(),
                        mock(FilterChain.class));
            }
            f.doFilter(new MockHttpServletRequest("DELETE", "/api/user"), accountBlocked, mock(FilterChain.class));
            SecurityContextHolder.clearContext();
            for (MockHttpServletResponse response : List.of(new MockHttpServletResponse(), ipBlocked)) {
                MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/mcp/oauth/authorize");
                request.setRemoteAddr(IP_CANARY);
                f.doFilter(request, response, mock(FilterChain.class));
            }
        });

        assertThat(accountBlocked.getStatus()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS.value());
        assertThat(ipBlocked.getStatus()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS.value());
        assertThat(store).containsKeys("delete-user:acct:" + ACCOUNT_CANARY, "oauth-authz:ip:" + IP_CANARY);
        assertThat(warnings)
                .extracting(ILoggingEvent::getFormattedMessage)
                .containsExactly(
                        "Rate limit exceeded: endpoint=DELETE_USER retryAfterSeconds="
                                + accountBlocked.getHeader(HttpHeaders.RETRY_AFTER),
                        "Rate limit exceeded: endpoint=OAUTH_AUTHORIZATION retryAfterSeconds="
                                + ipBlocked.getHeader(HttpHeaders.RETRY_AFTER));
        assertThat(warnings).allSatisfy(AuthRateLimitFilterTest::assertNoCanary);
    }

    @Test
    void shouldLogTheBackendFailureWithoutTheAccountOrIpBucketKey() throws Throwable {
        BucketResolver throwing = (key, config) -> {
            throw new IllegalStateException("bucket store down");
        };
        AuthRateLimitFilter f = filter(props(), throwing, metrics);
        MockHttpServletResponse refresh = new MockHttpServletResponse();
        MockHttpServletResponse authorization = new MockHttpServletResponse();

        List<ILoggingEvent> warnings = rateLimitWarnings(() -> {
            authenticateAs(ACCOUNT_CANARY);
            f.doFilter(new MockHttpServletRequest("POST", "/api/auth/refresh"), refresh, mock(FilterChain.class));
            SecurityContextHolder.clearContext();
            MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/mcp/oauth/authorize");
            request.setRemoteAddr(IP_CANARY);
            f.doFilter(request, authorization, mock(FilterChain.class));
        });

        // Both endpoints fail open, so the request still reaches the chain.
        assertThat(refresh.getStatus()).isEqualTo(HttpStatus.OK.value());
        assertThat(authorization.getStatus()).isEqualTo(HttpStatus.OK.value());
        assertThat(warnings)
                .extracting(ILoggingEvent::getFormattedMessage)
                .containsExactly(
                        "Rate limit backend error: endpoint=REFRESH",
                        "Rate limit backend error: endpoint=OAUTH_AUTHORIZATION");
        assertThat(warnings).allSatisfy(event -> {
            assertNoCanary(event);
            assertThat(event.getThrowableProxy()).isNotNull();
            assertThat(event.getThrowableProxy().getClassName()).isEqualTo(IllegalStateException.class.getName());
        });
    }

    private static void assertNoCanary(ILoggingEvent event) {
        assertThat(event.getFormattedMessage()).doesNotContain(ACCOUNT_CANARY).doesNotContain(IP_CANARY);
        assertThat(Arrays.toString(event.getArgumentArray()))
                .doesNotContain(ACCOUNT_CANARY)
                .doesNotContain(IP_CANARY);
    }

    private static List<ILoggingEvent> rateLimitWarnings(Executable action) throws Throwable {
        Logger logger = (Logger) LoggerFactory.getLogger(AuthRateLimitFilter.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            action.execute();
        } finally {
            logger.detachAppender(appender);
            appender.stop();
        }
        return appender.list.stream()
                .filter(event -> event.getMessage().startsWith("Rate limit"))
                .toList();
    }

    @Test
    void exportPostIsAccountKeyedAndDownloadIsNotLimited() throws Exception {
        authenticateAs("acct-42");
        AuthRateLimitFilter f = filter(props());

        f.doFilter(
                new MockHttpServletRequest("POST", "/api/user/exports"),
                new MockHttpServletResponse(),
                mock(FilterChain.class));
        assertThat(store).hasSize(1);
        assertThat(store.keySet().iterator().next()).contains("acct-42");

        store.clear();
        MockHttpServletRequest dl = new MockHttpServletRequest("GET", "/api/user/exports/abc/download");
        MockHttpServletResponse dlRes = new MockHttpServletResponse();
        FilterChain dlChain = mock(FilterChain.class);
        f.doFilter(dl, dlRes, dlChain);
        verify(dlChain, times(1)).doFilter(dl, dlRes);
        assertThat(store).isEmpty();
    }

    /** The download of a delivered access request reads every person-data store, so it shares the export budget. */
    @Test
    void deliveredRecordsDownloadIsAccountKeyedOnTheExportBudget() throws Exception {
        authenticateAs("acct-43");
        AuthRateLimitFilter f = filter(props());

        f.doFilter(
                new MockHttpServletRequest("GET", "/api/user/person-data-deliveries/abc/download"),
                new MockHttpServletResponse(),
                mock(FilterChain.class));

        assertThat(store.keySet())
                .singleElement()
                .satisfies(key -> assertThat(key).startsWith("export:").contains("acct-43"));

        store.clear();
        f.doFilter(
                new MockHttpServletRequest("GET", "/api/user/person-data-deliveries"),
                new MockHttpServletResponse(),
                mock(FilterChain.class));
        assertThat(store).as("the list is a cheap read").isEmpty();
    }
}
