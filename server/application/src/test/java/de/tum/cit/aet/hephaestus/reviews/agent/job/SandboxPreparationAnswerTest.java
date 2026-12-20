package de.tum.cit.aet.hephaestus.reviews.agent.job;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import de.tum.cit.aet.hephaestus.agentruns.gateway.AgentRunController;
import de.tum.cit.aet.hephaestus.agentruns.gateway.SandboxRun;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunAuthority;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunFence;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunKind;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.run.StaleRunException;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.AgentSandboxKind;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.AgentSandboxes;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.SourceCarrierSandboxes;
import de.tum.cit.aet.hephaestus.testconfig.ApplicationAdvices;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.core.MethodParameter;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.ResultMatcher;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * What a sandbox reads when its review's preparation fails, on each route that prepares it, with every advice of the
 * application: several of them name these failures or their causes.
 */
class SandboxPreparationAnswerTest extends BaseUnitTest {
    private static final SandboxRun RUN = new SandboxRun(
            new AgentSandboxes.LiveSandbox(UUID.randomUUID(), 1L, "review", AgentSandboxKind.REVIEW),
            new AgentRunFence(UUID.randomUUID(), 1L, 1),
            AgentRunKind.REVIEW,
            1);

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static final List<String> PATHS = List.of("/context", "/runtime", "/runtime/workspace");

    private final ReviewSandboxRuns reviews = mock(ReviewSandboxRuns.class);
    private final AgentRuns runs = mock(AgentRuns.class);
    private MockMvc mvc;

    private static final HandlerMethodArgumentResolver SANDBOX_RUN = new HandlerMethodArgumentResolver() {
        @Override
        public boolean supportsParameter(MethodParameter parameter) {
            return parameter.getParameterType() == SandboxRun.class;
        }

        @Override
        public Object resolveArgument(
                MethodParameter parameter,
                @Nullable ModelAndViewContainer container,
                NativeWebRequest request,
                @Nullable WebDataBinderFactory binder) {
            return RUN;
        }
    };

    @BeforeEach
    void setUp() {
        when(reviews.kind()).thenReturn(AgentRunKind.REVIEW);
        lenient().when(reviews.sandbox()).thenReturn(AgentSandboxKind.REVIEW);
        when(runs.isCurrent(any(), anyInt())).thenReturn(true);
        mvc = ApplicationAdvices.mvc(
                SANDBOX_RUN,
                new AgentRunController(
                        runs,
                        mock(AgentSandboxes.class),
                        mock(TransactionTemplate.class),
                        List.of(reviews),
                        mock(SourceCarrierSandboxes.class)),
                new ReviewSandboxController(reviews, runs, mock(AgentRunAuthority.class)));
    }

    private ResultActions answerTo(String path, RuntimeException failure) throws Exception {
        lenient().doThrow(failure).when(reviews).context(any());
        lenient().doThrow(failure).when(reviews).session(any());
        return mvc.perform(
                get("/internal/agent/runs/{runId}" + path, RUN.fence().runId()));
    }

    /** The failure that preparation raises when the sandbox shall call again. */
    private static RuntimeException unavailable(RuntimeException cause) {
        var busy = new ErrorResponseException(HttpStatus.SERVICE_UNAVAILABLE, cause);
        busy.setDetail("Review preparation is temporarily unavailable");
        busy.getHeaders().set("Retry-After", "1");
        return busy;
    }

    private static RuntimeException stale(RuntimeException cause) {
        return new StaleRunException(RUN.fence(), cause);
    }

    /** The whole body but {@code instance}, the request's path, which not every version of Spring fills in. */
    private static ResultMatcher body(String members) {
        return answer -> {
            var body = (ObjectNode) JSON.readTree(answer.getResponse().getContentAsString());
            body.remove("instance");
            assertThat(body).isEqualTo(JSON.readTree("{" + members + "}"));
        };
    }

    private static Stream<String> paths() {
        return PATHS.stream();
    }

    private static Stream<Arguments> pathsAndCauses() {
        return PATHS.stream()
                .flatMap(path -> Stream.of(
                                new OptimisticLockingFailureException("stale version"),
                                new ReviewJobStateConflictException("The frozen model is unavailable"),
                                new IllegalStateException("broken"))
                        .map(cause -> Arguments.of(path, cause)));
    }

    @ParameterizedTest
    @MethodSource("pathsAndCauses")
    void shouldTellTheSandboxToCallAgainWhateverMadePreparationUnavailable(String path, RuntimeException cause)
            throws Exception {
        answerTo(path, unavailable(cause))
                .andExpect(status().isServiceUnavailable())
                .andExpect(header().string("Retry-After", "1"))
                .andExpect(body("""
                        "status":503,"title":"Service Unavailable",\
                        "detail":"Review preparation is temporarily unavailable\""""));
    }

    @ParameterizedTest
    @MethodSource("pathsAndCauses")
    void shouldTellTheSandboxThatItsClaimEndedWhateverWriteFoundItOut(String path, RuntimeException cause)
            throws Exception {
        answerTo(path, stale(cause))
                .andExpect(status().isConflict())
                .andExpect(header().doesNotExist("Retry-After"))
                .andExpect(body("""
                        "status":409,"title":"Lease lost","detail":"This attempt no longer holds its lease.\""""));
    }

    @ParameterizedTest
    @MethodSource("paths")
    void shouldAnswerABareVersionConflictAsAConcurrentChange(String path) throws Exception {
        answerTo(path, new OptimisticLockingFailureException("stale version"))
                .andExpect(status().isConflict())
                .andExpect(header().doesNotExist("Retry-After"))
                .andExpect(body("""
                        "type":"https://docs.hephaestus.build/contributor/api-error-handling#concurrent-modification",\
                        "status":409,"title":"Concurrent modification",\
                        "detail":"The record changed while the server processed this request. Try again.\""""));
    }

    @ParameterizedTest
    @MethodSource("paths")
    void shouldAnswerABareJobStateConflictWithItsOwnReason(String path) throws Exception {
        answerTo(path, new ReviewJobStateConflictException("The frozen model is unavailable"))
                .andExpect(status().isConflict())
                .andExpect(header().doesNotExist("Retry-After"))
                .andExpect(body("""
                        "type":"https://docs.hephaestus.build/contributor/api-error-handling#agent-job-state-conflict",\
                        "status":409,"title":"Agent job state conflict","detail":"The frozen model is unavailable\""""));
    }

    @ParameterizedTest
    @MethodSource("paths")
    void shouldAnswerAnyOtherFailureAsTheServersOwnError(String path) throws Exception {
        answerTo(path, new IllegalStateException("broken"))
                .andExpect(status().isInternalServerError())
                .andExpect(header().doesNotExist("Retry-After"))
                .andExpect(jsonPath("$.title").value("Workspace operation failed"));
    }
}
