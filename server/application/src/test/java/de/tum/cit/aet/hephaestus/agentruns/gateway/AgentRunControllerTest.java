package de.tum.cit.aet.hephaestus.agentruns.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import de.tum.cit.aet.hephaestus.agentruns.run.AgentRun;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunAuthority;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunFence;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunKind;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunRef;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.AgentSandboxKind;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.AgentSandboxes;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.SourceCarrierSandboxes;
import de.tum.cit.aet.hephaestus.aimodels.agent.proxy.JobTokenAuthenticationFilter;
import de.tum.cit.aet.hephaestus.core.authority.AuthorityBoundary;
import de.tum.cit.aet.hephaestus.core.authority.AuthorityRefusal;
import de.tum.cit.aet.hephaestus.core.authority.AuthorityRefusedException;
import de.tum.cit.aet.hephaestus.core.exception.GlobalControllerAdvice;
import de.tum.cit.aet.hephaestus.observability.StructuredLogKeys;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import io.micrometer.tracing.Tracer;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

class AgentRunControllerTest extends BaseUnitTest {

    private static final long WORKSPACE = 7;
    private static final String SUBJECT = "review:42";
    private static final UUID RUN = UUID.fromString("0b1d4b71-5f1e-4a52-9a43-7e0c4b0d8a11");
    private static final AgentSandboxes.LiveSandbox SANDBOX =
            new AgentSandboxes.LiveSandbox(UUID.randomUUID(), WORKSPACE, SUBJECT, AgentSandboxKind.REVIEW);
    private static final AgentRunFence FENCE = new AgentRunFence(RUN, WORKSPACE, 3);

    private final AgentRuns runs = mock(AgentRuns.class);
    private final AgentRunAuthority authority = mock(AgentRunAuthority.class);
    private final SandboxRunKind review = mock(SandboxRunKind.class);
    private final AgentSandboxes sandboxes = mock(AgentSandboxes.class);
    private final SourceCarrierSandboxes carriers = mock(SourceCarrierSandboxes.class);
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        var transactions = mock(TransactionTemplate.class);
        lenient()
                .when(transactions.execute(any()))
                .thenAnswer(invocation -> invocation
                        .<TransactionCallback<?>>getArgument(0)
                        .doInTransaction(mock(TransactionStatus.class)));
        when(review.kind()).thenReturn(AgentRunKind.REVIEW);
        lenient().when(review.sandbox()).thenReturn(AgentSandboxKind.REVIEW);
        var run = mock(AgentRun.class);
        // Shared by the cases that reach the run; a refused header never does.
        lenient().when(run.getConcurrencyKey()).thenReturn(SUBJECT);
        lenient().when(run.getKind()).thenReturn(AgentRunKind.REVIEW);
        lenient().when(run.getAttempt()).thenReturn(1);
        lenient().when(runs.find(new AgentRunRef(RUN, WORKSPACE))).thenReturn(Optional.of(run));
        mvc = MockMvcBuilders.standaloneSetup(
                        new AgentRunController(runs, sandboxes, transactions, List.of(review), carriers))
                // The global advice too, whose handler of every exception must not answer a stale claim first.
                .setControllerAdvice(new GlobalControllerAdvice(), new AgentGatewayErrors())
                .setCustomArgumentResolvers(new SandboxRunArgumentResolver(runs, authority, Tracer.NOOP))
                .build();
        SecurityContextHolder.getContext()
                .setAuthentication(UsernamePasswordAuthenticationToken.authenticated(SANDBOX, null, List.of()));
    }

    @AfterEach
    void clearSandbox() {
        SecurityContextHolder.clearContext();
        // The token filter, which this standalone setup leaves out, removes the run's fields after each request.
        MDC.clear();
    }

    private static MockHttpServletRequestBuilder claimed(MockHttpServletRequestBuilder request) {
        return request.header(SandboxRunArgumentResolver.RUN_HEADER, RUN.toString())
                .header(SandboxRunArgumentResolver.EPOCH_HEADER, "3");
    }

    private static SandboxRun run() {
        return new SandboxRun(SANDBOX, FENCE, AgentRunKind.REVIEW, 1);
    }

    @Test
    void shouldServeTheRunsContextFromItsKindWhileTheClaimHoldsIt() throws Exception {
        when(runs.isCurrent(FENCE.run(), 3)).thenReturn(true);
        var logContext = new AtomicReference<@Nullable Map<String, String>>();
        when(review.context(run())).thenAnswer(invocation -> {
            logContext.set(MDC.getCopyOfContextMap());
            return new JsonMapper().createObjectNode().put("practice", "names");
        });

        mvc.perform(claimed(get("/internal/agent/runs/{runId}/context", RUN)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.practice").value("names"));
        assertThat(logContext.get())
                .as("the kind's records name the run that the resolver checked")
                .containsEntry(StructuredLogKeys.RUN_ID, RUN.toString())
                .containsEntry(StructuredLogKeys.RUN_EPOCH, "3")
                .containsEntry(StructuredLogKeys.SUBJECT_KEY, SUBJECT)
                .containsEntry(StructuredLogKeys.WORKSPACE_ID, Long.toString(WORKSPACE))
                .containsEntry(StructuredLogKeys.REVIEW_ID, "42");
    }

    @Test
    void shouldAnswerAStaleClaimWithTheLeaseLostConflict() throws Exception {
        when(runs.isCurrent(FENCE.run(), 3)).thenReturn(false);

        mvc.perform(claimed(get("/internal/agent/runs/{runId}/context", RUN)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value(JobTokenAuthenticationFilter.ATTEMPT_ENDED));
        verify(review, never()).context(any());
    }

    @Test
    void shouldRefuseTheContextWithItsReasonWhenTheRunsAuthorityNarrowed() throws Exception {
        when(runs.isCurrent(FENCE.run(), 3)).thenReturn(true);
        doThrow(new AuthorityRefusedException(new AuthorityRefusal(
                        AuthorityBoundary.CONTEXT_READ, AuthorityRefusal.Reason.WORKSPACE_AUTHORITY_NARROWED)))
                .when(authority)
                .require(FENCE, AuthorityBoundary.CONTEXT_READ);

        mvc.perform(claimed(get("/internal/agent/runs/{runId}/context", RUN)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value(JobTokenAuthenticationFilter.ATTEMPT_ENDED))
                .andExpect(jsonPath("$.boundary").value("CONTEXT_READ"))
                .andExpect(jsonPath("$.reason").value("WORKSPACE_AUTHORITY_NARROWED"));
        verify(review, never()).context(any());
    }

    @Test
    void shouldRenewALeaseWithoutTheContextReadRecheck() throws Exception {
        when(runs.renew(FENCE)).thenReturn(Optional.of(Instant.parse("2026-11-09T12:05:00Z")));

        mvc.perform(claimed(post("/internal/agent/runs/{runId}/lease", RUN))).andExpect(status().isOk());
        verify(authority, never()).require(any(), any());
    }

    @Test
    void shouldRenewTheLeaseAndAnswerItsNewEnd() throws Exception {
        Instant until = Instant.parse("2026-11-09T12:05:00Z");
        when(runs.renew(FENCE)).thenReturn(Optional.of(until));

        mvc.perform(claimed(post("/internal/agent/runs/{runId}/lease", RUN)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.leasedUntil").exists());

        when(runs.renew(FENCE)).thenReturn(Optional.empty());
        mvc.perform(claimed(post("/internal/agent/runs/{runId}/lease", RUN))).andExpect(status().isConflict());
    }

    /**
     * #5277: a run whose sandbox received a repository's content retires the sandbox when it ends, after the end commits.
     * A run whose sandbox received none leaves it warm, and an end that the run no longer holds retires nothing.
     */
    @Test
    void shouldRetireTheSandboxAtTheRunsEndOnlyWhenItCarriesASource() throws Exception {
        when(review.end(run(), SandboxRunKind.Outcome.COMPLETED, null, null)).thenReturn(true, true, false);
        when(carriers.carries(SANDBOX)).thenReturn(true, false, true);

        for (int end = 0; end < 2; end++)
            mvc.perform(claimed(post("/internal/agent/runs/{runId}/end", RUN))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"outcome\":\"completed\"}"))
                    .andExpect(status().isNoContent());
        mvc.perform(claimed(post("/internal/agent/runs/{runId}/end", RUN))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"outcome\":\"completed\"}"))
                .andExpect(status().isConflict());

        verify(carriers, times(1)).retire(SANDBOX);
    }

    @Test
    void shouldEndTheRunThroughItsKindAndAnswerAStaleEndAsLeaseLost() throws Exception {
        when(review.end(run(), SandboxRunKind.Outcome.HANDED_ON, null, null)).thenReturn(true);
        mvc.perform(claimed(post("/internal/agent/runs/{runId}/end", RUN))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"outcome\":\"handed_on\"}"))
                .andExpect(status().isNoContent());

        when(review.end(run(), SandboxRunKind.Outcome.COMPLETED, null, null)).thenReturn(false);
        mvc.perform(claimed(post("/internal/agent/runs/{runId}/end", RUN))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"outcome\":\"completed\"}"))
                .andExpect(status().isConflict());

        mvc.perform(claimed(post("/internal/agent/runs/{runId}/end", RUN))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"outcome\":\"done\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void shouldHandOnTheRunOfAnUnisolatedSandboxAndRevokeTheSandboxEvenWhenTheRunMovedOn() throws Exception {
        when(review.end(run(), SandboxRunKind.Outcome.HANDED_ON, null, null)).thenReturn(true, false);

        mvc.perform(claimed(post("/internal/agent/runs/{runId}/end", RUN))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"outcome\":\"unisolated\"}"))
                .andExpect(status().isNoContent());
        mvc.perform(claimed(post("/internal/agent/runs/{runId}/end", RUN))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"outcome\":\"unisolated\"}"))
                .andExpect(status().isConflict());

        verify(sandboxes, times(2)).revoke(SANDBOX, AgentSandboxes.Revocation.UNISOLATED);
    }

    @Test
    void shouldPassTheHandOnCauseThatTheLoopEchoesToTheKind() throws Exception {
        when(review.end(run(), SandboxRunKind.Outcome.HANDED_ON, "PROVIDER", null))
                .thenReturn(true);

        mvc.perform(claimed(post("/internal/agent/runs/{runId}/end", RUN))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"outcome\":\"handed_on\",\"cause\":\"PROVIDER\"}"))
                .andExpect(status().isNoContent());
    }

    @Test
    void shouldAnswerARunOfAnotherSubjectOrClaimAsNoRoute() throws Exception {
        // The headers must name the route's run, and an epoch.
        mvc.perform(get("/internal/agent/runs/{runId}/context", RUN)
                        .header(
                                SandboxRunArgumentResolver.RUN_HEADER,
                                UUID.randomUUID().toString())
                        .header(SandboxRunArgumentResolver.EPOCH_HEADER, "3"))
                .andExpect(status().isNotFound());
        mvc.perform(get("/internal/agent/runs/{runId}/context", RUN)
                        .header(SandboxRunArgumentResolver.RUN_HEADER, RUN.toString()))
                .andExpect(status().isNotFound());

        // A run of the workspace whose subject is another sandbox's.
        var other = mock(AgentRun.class);
        when(other.getConcurrencyKey()).thenReturn("review:43");
        when(runs.find(new AgentRunRef(RUN, WORKSPACE))).thenReturn(Optional.of(other));
        mvc.perform(claimed(get("/internal/agent/runs/{runId}/context", RUN))).andExpect(status().isNotFound());

        // A run of another workspace is no run of this one.
        when(runs.find(new AgentRunRef(RUN, WORKSPACE))).thenReturn(Optional.empty());
        mvc.perform(claimed(post("/internal/agent/runs/{runId}/lease", RUN))).andExpect(status().isNotFound());
        verify(runs, never()).renew(any());
    }

    @Test
    void shouldAnswerARunOfAKindThatNoSandboxDrivesAsNoRoute() throws Exception {
        when(runs.isCurrent(FENCE.run(), 3)).thenReturn(true);
        var unserved = MockMvcBuilders.standaloneSetup(new AgentRunController(
                        runs,
                        sandboxes,
                        mock(TransactionTemplate.class),
                        List.of(),
                        mock(SourceCarrierSandboxes.class)))
                .setControllerAdvice(new AgentGatewayErrors())
                .setCustomArgumentResolvers(new SandboxRunArgumentResolver(runs, authority, Tracer.NOOP))
                .build();

        unserved.perform(claimed(get("/internal/agent/runs/{runId}/context", RUN)))
                .andExpect(status().isNotFound());
        unserved.perform(claimed(post("/internal/agent/runs/{runId}/end", RUN))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"outcome\":\"completed\"}"))
                .andExpect(status().isNotFound());
    }
}
