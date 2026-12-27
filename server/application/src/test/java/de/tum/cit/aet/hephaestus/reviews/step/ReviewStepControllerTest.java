package de.tum.cit.aet.hephaestus.reviews.step;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.gateway.SandboxRun;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunFence;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunKind;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.AgentSandboxKind;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.AgentSandboxes;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.core.MethodParameter;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;
import tools.jackson.databind.node.JsonNodeFactory;

/** What the routes take from a program, before anything is stored. */
class ReviewStepControllerTest extends BaseUnitTest {
    private static final String DIGEST = "a".repeat(64);
    private static final UUID STEP = UUID.randomUUID();
    private static final String FINISH = STEP + "/finish";

    private final ReviewSteps steps = mock(ReviewSteps.class);
    private final AgentRunFence fence = new AgentRunFence(UUID.randomUUID(), 1L, 1);

    @Test
    void shouldAnswerABegunStepWithoutAnOutputAndADoneStepWithIt() throws Exception {
        when(steps.begin(eq(fence), any()))
                .thenReturn(new ReviewSteps.Begun(STEP, 2, null))
                .thenReturn(new ReviewSteps.Begun(STEP, 1, JsonNodeFactory.instance.nullNode()));

        assertThat(call("begin", begin("read", "null", "")).getContentAsString())
                .contains("\"done\":false", "\"tryNumber\":2")
                .doesNotContain("output");
        assertThat(call("begin", begin("read", "null", "")).getContentAsString())
                .as("a stored null")
                .contains("\"done\":true", "\"output\":null");
    }

    @Test
    void shouldTakeTheKeyOfARoundOnlyWithItsDigestInThePath() throws Exception {
        when(steps.begin(any(), any())).thenReturn(new ReviewSteps.Begun(STEP, 1, null));
        String path = "read[" + CanonicalDigest.sha256Hex("a.ts").substring(0, 32) + "]";

        assertThat(call("begin", begin(path, "\"a.ts\"", "")).getStatus()).isEqualTo(200);
        assertThat(call("begin", begin(path, "\"b.ts\"", "")).getStatus()).isEqualTo(422);
        assertThat(call("begin", begin(path, "null", "")).getStatus()).isEqualTo(422);
        assertThat(call("begin", begin("read", "\"a.ts\"", "")).getStatus()).isEqualTo(422);
    }

    @ParameterizedTest
    @ValueSource(strings = {"Not A Path", "a//b", "read\\u0000"})
    void shouldRefuseAPathOfAnotherShapeAlsoAsADependency(String path) throws Exception {
        assertThat(call("begin", begin(path, "null", "")).getStatus()).isEqualTo(422);
        assertThat(call("begin", begin("read", "null", "\"" + path + "\"")).getStatus())
                .isEqualTo(422);
        verifyNoInteractions(steps);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{\"status\":\"SUCCEEDED\"}",
                "{\"status\":\"SUCCEEDED\",\"output\":1,\"reason\":\"LIMIT\"}",
                "{\"status\":\"FAILED\"}",
                "{\"status\":\"FAILED\",\"reason\":\"LIMIT\",\"output\":1}"
            })
    void shouldRefuseAnEndThatIsNeitherASuccessNorAFailure(String body) throws Exception {
        assertThat(call(FINISH, body).getStatus()).isEqualTo(422);
        verifyNoInteractions(steps);
    }

    @Test
    void shouldTakeBothEndsOfAStep() throws Exception {
        assertThat(call(FINISH, "{\"status\":\"SUCCEEDED\",\"output\":null}").getStatus())
                .isEqualTo(204);
        verify(steps).succeed(fence, STEP, JsonNodeFactory.instance.nullNode());

        assertThat(call(FINISH, "{\"status\":\"FAILED\",\"reason\":\"READ_DENIED\"}")
                        .getStatus())
                .isEqualTo(204);
        verify(steps).fail(fence, STEP, ReviewStepReason.READ_DENIED, null);
    }

    @Test
    void shouldRefuseABodyThatIsNoReadableJson() throws Exception {
        String deep = "{\"status\":\"SUCCEEDED\",\"output\":" + "[".repeat(100_000) + "]".repeat(100_000) + "}";
        // The first byte of a pair, and then the closing quote instead of the second byte.
        byte[] broken = "{\"status\":\"SUCCEEDED\",\"output\":\"\u00c3\"}".getBytes(StandardCharsets.ISO_8859_1);

        assertThat(call(FINISH, deep).getStatus()).isEqualTo(400);
        assertThat(call(FINISH, broken, AgentRunKind.REVIEW).getStatus()).isEqualTo(400);
        verifyNoInteractions(steps);
    }

    @Test
    void shouldBeNoRouteForARunOfAnotherKind() throws Exception {
        byte[] body = begin("read", "null", "").getBytes(StandardCharsets.UTF_8);

        assertThat(call("begin", body, AgentRunKind.TURN).getStatus()).isEqualTo(404);
        verifyNoInteractions(steps);
    }

    private static String begin(String path, String loopKey, String dependsOn) {
        return """
                {"path":"%s","kind":"READ","loopKey":%s,"workflowDigest":"%s","inputDigest":"%s","dependsOn":[%s]}
                """.formatted(path, loopKey, DIGEST, DIGEST, dependsOn);
    }

    private MockHttpServletResponse call(String route, String body) throws Exception {
        return call(route, body.getBytes(StandardCharsets.UTF_8), AgentRunKind.REVIEW);
    }

    private MockHttpServletResponse call(String route, byte[] body, AgentRunKind kind) throws Exception {
        var run = new SandboxRun(
                new AgentSandboxes.LiveSandbox(UUID.randomUUID(), 1L, "review", AgentSandboxKind.REVIEW),
                fence,
                kind,
                1);
        return MockMvcBuilders.standaloneSetup(new ReviewStepController(steps))
                .setCustomArgumentResolvers(new HandlerMethodArgumentResolver() {
                    @Override
                    public boolean supportsParameter(MethodParameter parameter) {
                        return parameter.getParameterType() == SandboxRun.class;
                    }

                    @Override
                    public Object resolveArgument(
                            MethodParameter parameter,
                            @Nullable ModelAndViewContainer container,
                            NativeWebRequest request,
                            @Nullable WebDataBinderFactory binders) {
                        return run;
                    }
                })
                .build()
                .perform(MockMvcRequestBuilders.post("/internal/agent/runs/{runId}/steps/" + route, fence.runId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andReturn()
                .getResponse();
    }
}
