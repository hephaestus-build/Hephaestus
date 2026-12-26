package de.tum.cit.aet.hephaestus.aimodels.proxy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.attempt.AttemptJwt;
import de.tum.cit.aet.hephaestus.agentruns.attempt.AttemptTokenVerifier;
import de.tum.cit.aet.hephaestus.agentruns.proxy.ProxyAttempt;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunBand;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunFacts;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunKind;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunRef;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunState;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurnRepository;
import de.tum.cit.aet.hephaestus.reviews.call.ReviewCallFixtures;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewRunKind;
import de.tum.cit.aet.hephaestus.reviews.job.RuntimeJobTestData;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobStatus;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.ReviewJobFixtures;
import jakarta.servlet.ServletException;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

class JobTokenAuthenticationFilterTest extends BaseUnitTest {
    private final ReviewJobRepository jobs = mock(ReviewJobRepository.class);
    private final ConversationTurnRepository turns = mock(ConversationTurnRepository.class);

    private final AttemptTokenVerifier verifier = mock(AttemptTokenVerifier.class);
    private final AgentRuns runs = mock(AgentRuns.class);
    private final JobTokenAuthenticationFilter filter = new JobTokenAuthenticationFilter(
            ReviewCallFixtures.attempts(jobs, runs), runs, verifier, null, Map.of(), mock(ProxyAccounting.class));

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
        MDC.clear();
    }

    @Test
    void shouldScopeGatewayLogsToTheClaimAndRestoreTheCallerEvenWhenTheRequestFails() {
        var job = running();
        var jwt = jwt(job);
        var ref = new AgentRunRef(jwt.runId(), job.getWorkspaceId());
        String subject = "review:" + job.getReviewId();
        var run = new AgentRunFacts(
                jwt.runId(),
                AgentRunKind.REVIEW,
                AgentRunBand.BACKGROUND,
                subject,
                AgentRunState.LEASED,
                jwt.epoch(),
                0,
                Instant.EPOCH,
                null,
                null,
                Instant.EPOCH,
                Instant.EPOCH);
        when(verifier.verify("valid-token")).thenReturn(jwt);
        when(jobs.findCall(job.getId(), job.getWorkspaceId()))
                .thenAnswer(read -> Optional.of(RuntimeJobTestData.call(job)));
        when(runs.isCurrent(ref, jwt.epoch())).thenReturn(true);
        when(runs.facts(ref)).thenReturn(Optional.of(run));
        var previous = Map.of("run.id", "parent", "review.id", "parent-review", "custom", "kept");
        MDC.setContextMap(previous);

        assertThatThrownBy(() -> filter.doFilter(
                        request("/internal/llm/responses", "Bearer valid-token"),
                        new MockHttpServletResponse(),
                        (incoming, outgoing) -> {
                            assertThat(MDC.get("run.id")).isEqualTo(jwt.runId().toString());
                            assertThat(MDC.get("job.id")).isEqualTo(job.getId().toString());
                            assertThat(MDC.get("run.epoch")).isEqualTo(Integer.toString(jwt.epoch()));
                            assertThat(MDC.get("job.attempt"))
                                    .isEqualTo(Integer.toString(ReviewRunKind.attempt(jwt.epoch())));
                            assertThat(MDC.get("subject.key")).isEqualTo(subject);
                            assertThat(MDC.get("review.id"))
                                    .isEqualTo(job.getReviewId().toString());
                            throw new ServletException("Request failed");
                        }))
                .isInstanceOf(ServletException.class);
        assertThat(MDC.getCopyOfContextMap()).isEqualTo(previous);
    }

    @Test
    void admissionAuthenticatesWithoutConfigurationOrSpendQueries() throws Exception {
        var job = running();
        var jwt = jwt(job);
        when(verifier.verify("valid-token")).thenReturn(jwt);
        when(jobs.findCall(job.getId(), job.getWorkspaceId()))
                .thenAnswer(read -> Optional.of(RuntimeJobTestData.call(job)));
        when(runs.isCurrent(new AgentRunRef(jwt.runId(), job.getWorkspaceId()), ReviewRunKind.epoch(job.getAttempt())))
                .thenReturn(true);
        var request = request("/internal/llm/admit-results", "Bearer valid-token");
        var response = new MockHttpServletResponse();
        var principal = new AtomicReference<Authentication>();
        filter.doFilter(
                request,
                response,
                (incoming, outgoing) -> principal.set(Objects.requireNonNull(
                        SecurityContextHolder.getContext().getAuthentication())));
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(principal.get()).isInstanceOf(JobTokenAuthentication.class);
        assertThat(((JobTokenAuthentication) principal.get()).getPrincipal().job())
                .isEqualTo(ProxyAttempt.of(jwt));
        assertThat(job.getConfigSnapshot()).isNull();
        verify(jobs).findCall(job.getId(), job.getWorkspaceId());
        verify(runs)
                .isCurrent(new AgentRunRef(jwt.runId(), job.getWorkspaceId()), ReviewRunKind.epoch(job.getAttempt()));
        verifyNoMoreInteractions(jobs);
    }

    @Test
    void shouldRefuseTheRetiredTurnTokenEvenWhenItNamesAReviewJob() throws Exception {
        var job = running();
        Instant now = Instant.now();
        var retired = new AttemptJwt(
                AttemptJwt.Kind.TURN,
                job.getId(),
                job.getWorkspaceId(),
                1,
                job.getRunId(),
                Set.of("llm_proxy"),
                "retired",
                now,
                now.plusSeconds(60),
                now.plusSeconds(30));
        when(verifier.verify("turn-token")).thenReturn(retired);
        var response = new MockHttpServletResponse();

        filter.doFilter(request("/internal/llm/responses", "Bearer turn-token"), response, (incoming, outgoing) -> {
            throw new AssertionError("A retired TURN token reached the model gateway");
        });

        assertThat(response.getStatus()).isEqualTo(401);
        verifyNoInteractions(jobs, runs);
    }

    @Test
    void reviewTokenNamingATurnIsUnauthorized() throws Exception {
        // One token type for both kinds: the kind decides which rows the id may name.
        var jwt = jwt(UUID.randomUUID(), 7L, 2);
        when(verifier.verify("valid-token")).thenReturn(jwt);
        when(jobs.findCall(jwt.id(), jwt.workspaceId())).thenReturn(Optional.empty());
        var response = new MockHttpServletResponse();
        filter.doFilter(request("/internal/llm/responses", "Bearer valid-token"), response, (incoming, outgoing) -> {
            throw new AssertionError("A review token served as a turn");
        });
        assertThat(response.getStatus()).isEqualTo(401);
        verifyNoInteractions(turns);
    }

    @ParameterizedTest
    @ValueSource(strings = {"workspace", "path"})
    void rejectsCredentialOutsideItsOwnJob(String mismatch) throws Exception {
        var job = running();
        var jwt = jwt(job.getId(), mismatch.equals("workspace") ? 999L : job.getWorkspaceId(), job.getAttempt());
        when(verifier.verify("valid-token")).thenReturn(jwt);
        when(jobs.findCall(job.getId(), job.getWorkspaceId()))
                .thenAnswer(read -> Optional.of(RuntimeJobTestData.call(job)));
        var request = request(
                mismatch.equals("path") ? "/internal/llm/runtime/" + UUID.randomUUID() : "/internal/llm/admit-results",
                "Bearer valid-token");
        var response = new MockHttpServletResponse();
        filter.doFilter(request, response, (incoming, outgoing) -> {
            throw new AssertionError("Unauthenticated request served");
        });
        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(response.getContentAsString()).isEmpty();
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }

    @Test
    void modelCallOfAnAttemptThatNoLongerHoldsItsLeaseGetsTheAttemptEndedConflict() throws Exception {
        // A requeue, another lease or a terminal status all leave no live lease for this credential
        // (ReviewJobLeaseIntegrationTest); the gateway asks only that.
        var job = running();
        var jwt = jwt(job);
        when(verifier.verify("valid-token")).thenReturn(jwt);
        when(jobs.findCall(job.getId(), job.getWorkspaceId()))
                .thenAnswer(read -> Optional.of(RuntimeJobTestData.call(job)));
        when(runs.isCurrent(new AgentRunRef(jwt.runId(), job.getWorkspaceId()), ReviewRunKind.epoch(job.getAttempt())))
                .thenReturn(false);
        var response = new MockHttpServletResponse();
        filter.doFilter(request("/internal/llm/responses", "Bearer valid-token"), response, (incoming, outgoing) -> {
            throw new AssertionError("Lost attempt served");
        });
        assertThat(response.getStatus()).isEqualTo(409);
        assertThat(response.getContentAsString()).isEqualTo(ProxyAttempt.ATTEMPT_ENDED);
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }

    @Test
    void nonOwnerResultUploadReportsConflictOnlyForItsOwnRuntimeUrl() throws Exception {
        // The job runs, but no longer under this credential's lease.
        var job = running();
        when(verifier.verify("valid-token")).thenReturn(jwt(job));
        when(jobs.findCall(job.getId(), job.getWorkspaceId()))
                .thenAnswer(read -> Optional.of(RuntimeJobTestData.call(job)));
        for (var id : new UUID[] {job.getId(), UUID.randomUUID()}) {
            var response = new MockHttpServletResponse();
            filter.doFilter(
                    request("/internal/llm/runtime/" + id + "/result", "Bearer valid-token"),
                    response,
                    (incoming, outgoing) -> {
                        throw new AssertionError("Non-owner upload served");
                    });
            assertThat(response.getStatus()).isEqualTo(id.equals(job.getId()) ? 409 : 401);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"Bearer", "Bearer one two", "Basic one", "bearer "})
    void rejectsMalformedAuthorizationWithoutLookingUpAJob(String header) throws Exception {
        var response = new MockHttpServletResponse();
        filter.doFilter(request("/internal/llm/admit-results", header), response, (incoming, outgoing) -> {
            throw new AssertionError("Malformed credential served");
        });
        assertThat(response.getStatus()).isEqualTo(401);
        verifyNoInteractions(verifier, jobs);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "8.8.8.8",
                "deadbeef",
                "localhost",
                "2001:db8::1",
                "fec0::1",
                // The first bytes of a private range of the other family.
                "a00::1",
                "c0a8::1",
                "253.0.0.1",
                "254.128.0.1"
            })
    void rejectsNonprivateLiteralsAndHostnamesBeforeCredentialVerification(String address) throws Exception {
        var request = request("/internal/llm/admit-results", "Bearer valid-token");
        request.setRemoteAddr(address);
        var response = new MockHttpServletResponse();
        filter.doFilter(request, response, (incoming, outgoing) -> {
            throw new AssertionError("Public gateway served");
        });
        assertThat(response.getStatus()).isEqualTo(401);
        verifyNoInteractions(verifier, jobs);
    }

    @ParameterizedTest
    @ValueSource(strings = {"fc00::1", "fd12:3456:789a::2"})
    void shouldAuthenticateAnIpv6PrivateGateway(String address) throws Exception {
        var job = running();
        var jwt = jwt(job);
        when(verifier.verify("valid-token")).thenReturn(jwt);
        when(jobs.findCall(job.getId(), job.getWorkspaceId()))
                .thenAnswer(read -> Optional.of(RuntimeJobTestData.call(job)));
        when(runs.isCurrent(new AgentRunRef(jwt.runId(), job.getWorkspaceId()), ReviewRunKind.epoch(job.getAttempt())))
                .thenReturn(true);
        var request = request("/internal/llm/admit-results", "Bearer valid-token");
        request.setRemoteAddr(address);
        var response = new MockHttpServletResponse();
        var served = new AtomicBoolean();
        filter.doFilter(request, response, (incoming, outgoing) -> served.set(true));
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(served).isTrue();
    }

    private static ReviewJob running() {
        var job = new ReviewJob();
        job.setId(UUID.randomUUID());
        RuntimeJobTestData.initialize(job, 7L);
        ReviewJobFixtures.withStatus(job, ReviewJobStatus.RUNNING);
        RuntimeJobTestData.attempt(job, 3);
        return job;
    }

    private static AttemptJwt jwt(ReviewJob job) {
        return jwt(job.getId(), job.getWorkspaceId(), job.getAttempt(), job.getRunId());
    }

    private static AttemptJwt jwt(UUID id, long workspace, int attempt) {
        return jwt(id, workspace, attempt, UUID.randomUUID());
    }

    private static AttemptJwt jwt(UUID id, long workspace, int attempt, UUID runId) {
        var now = Instant.now();
        return new AttemptJwt(
                AttemptJwt.Kind.REVIEW,
                id,
                workspace,
                ReviewRunKind.epoch(attempt),
                runId,
                Set.of("llm_proxy"),
                UUID.randomUUID().toString(),
                now,
                now.plusSeconds(60),
                now.plusSeconds(30));
    }

    private static MockHttpServletRequest request(String path, String authorization) {
        var request = new MockHttpServletRequest("POST", path);
        request.setRemoteAddr("127.0.0.1");
        request.addHeader("Authorization", authorization);
        return request;
    }
}
