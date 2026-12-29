package de.tum.cit.aet.hephaestus.aimodels.proxy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import de.tum.cit.aet.hephaestus.agentruns.gateway.AgentGatewayErrors;
import de.tum.cit.aet.hephaestus.platform.errors.GlobalControllerAdvice;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import org.junit.jupiter.api.Test;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * A write that waited past the pool's lock bound answers a sandbox {@code 503}, which the runner retries: never a
 * {@code 409}, which it reads as a refusal, and never a capture failure.
 */
class SandboxBusyAnswerTest extends BaseUnitTest {
    private static final CannotAcquireLockException LOCK_TIMEOUT =
            new CannotAcquireLockException("canceling statement due to lock timeout");

    @Test
    void shouldAnswerAModelCallBusyWhenItsAdmissionWaitedPastTheLockBound() throws Exception {
        var proxy = mock(LlmProxyService.class);
        when(proxy.proxy(any(), any(), any(), any())).thenThrow(LOCK_TIMEOUT);

        var response = gateway(new LlmProxyController(proxy))
                .perform(post("/internal/llm/responses")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andReturn()
                .getResponse();

        assertThat(response.getStatus()).isEqualTo(503);
    }

    private static MockMvc gateway(Object controller) {
        return MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new AgentGatewayErrors(), new GlobalControllerAdvice())
                .build();
    }
}
