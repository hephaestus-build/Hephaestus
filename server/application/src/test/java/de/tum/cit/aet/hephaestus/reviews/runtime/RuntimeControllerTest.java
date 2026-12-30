package de.tum.cit.aet.hephaestus.reviews.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.aimodels.runtime.RuntimePayments;
import de.tum.cit.aet.hephaestus.aimodels.runtime.SessionCallbacks;
import de.tum.cit.aet.hephaestus.aimodels.runtime.SessionCallbacks.Binding;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestTransactions;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import tools.jackson.databind.node.JsonNodeFactory;

@Tag("unit")
class RuntimeControllerTest {
    private final ReviewOperations operations = mock(ReviewOperations.class);
    private final SessionCallbacks mentor = mock(SessionCallbacks.class);
    private final RuntimeController controller = new RuntimeController(
            operations,
            new SessionOperations(List.of(mentor), mock(RuntimePayments.class), mock(ReviewRequestTransactions.class)));
    private final UUID run = UUID.fromString("00000000-0000-0000-0000-000000000001");

    private MockHttpServletRequest request(String workspace, String owner, String generation) {
        var request = new MockHttpServletRequest();
        request.addHeader("X-Runtime-Workspace", workspace);
        request.addHeader("X-Runtime-Owner", "run:" + owner);
        request.addHeader("X-Runtime-Principal", "system");
        request.addHeader("X-Runtime-Audience", "PERSONAL");
        request.addHeader("X-Runtime-Generation", generation);
        var body = """
            {"op":"record","key":"1","workspace":"%s","body":{"run":"%s"}}
            """.formatted(workspace, run);
        request.setContent(body.getBytes(StandardCharsets.UTF_8));
        return request;
    }

    @Test
    void shouldOnlyAcceptBoundedPausesOnAnUncertainDispatchWithoutUsage() {
        var body = JsonNodeFactory.instance
                .objectNode()
                .put("lease", "one")
                .put("end", "uncertain")
                .put("reason", "UNCERTAIN")
                .put("cooldownMs", 5000);
        RuntimeProtocol.settlement(body);
        for (long invalid : new long[] {-1, 0, 2147483648L}) {
            body.put("cooldownMs", invalid);
            assertThatThrownBy(() -> RuntimeProtocol.settlement(body)).hasMessage("invalid");
        }
        body.put("cooldownMs", 5000).put("end", "failed");
        assertThatThrownBy(() -> RuntimeProtocol.settlement(body)).hasMessage("invalid");
        body.put("end", "uncertain").putObject("usage");
        assertThatThrownBy(() -> RuntimeProtocol.settlement(body)).hasMessage("invalid");
    }

    @Test
    void shouldRejectAliasesAndMixedHeadersBeforeDispatch() throws IOException {
        var duplicate = request("7", run.toString(), "1");
        duplicate.addHeader("X-Runtime-Audience", "BOARD");
        for (var request : new MockHttpServletRequest[] {
            duplicate,
            request("07", run.toString(), "1"),
            request("7", "0-0-0-0-1", "1"),
            request("7", run.toString(), "+1"),
            request("7", UUID.randomUUID().toString(), "1")
        }) {
            var refusal = controller.invoke("record", request);
            assertThat(refusal.path("reason").asString("")).isEqualTo("denied");
        }
        verifyNoInteractions(operations);
    }

    @Test
    void shouldPassTheExactBindingToTheOperation() throws IOException {
        var binding = new RuntimeBinding(7, run, "system", 1, "PERSONAL");
        when(operations.invoke(eq(binding), eq("record"), any()))
                .thenReturn(RuntimeProtocol.object().put("position", 1));
        var accepted = controller.invoke("record", request("7", run.toString(), "1"));
        assertThat(accepted.at("/value/position").intValue()).isEqualTo(1);
    }

    private MockHttpServletRequest session(String audience, String principal) {
        var request = new MockHttpServletRequest();
        request.addHeader("X-Runtime-Workspace", "7");
        request.addHeader("X-Runtime-Owner", "mentor:4");
        request.addHeader("X-Runtime-Principal", principal);
        request.addHeader("X-Runtime-Audience", audience);
        request.addHeader("X-Runtime-Generation", "1");
        request.setContent("""
            {"op":"context","key":"1","workspace":"7","body":{"owner":{"kind":"mentor","person":"4"}}}
            """.getBytes(StandardCharsets.UTF_8));
        return request;
    }

    @Test
    void shouldRequireTheCurrentBoardReviewAndResultAndRefusePersonalAliases() throws IOException {
        var result = UUID.randomUUID();
        var board = session("BOARD", "account:4");
        board.addHeader("X-Runtime-Review", run.toString());
        var personal = session("PERSONAL", "account:4");
        personal.addHeader("X-Runtime-Result", result.toString());
        for (var req :
                List.of(board, personal, session("PERSONAL", "account:3"), session("OPERATIONAL", "account:4"))) {
            assertThat(controller.invoke("context", req).path("ok").asBoolean()).isFalse();
        }
        verifyNoInteractions(mentor, operations);
        board = session("BOARD", "account:4");
        board.addHeader("X-Runtime-Review", run.toString());
        board.addHeader("X-Runtime-Result", result.toString());
        var exact = new Binding(7, "mentor:4", 4, 1, "BOARD", run, result);
        when(mentor.kind()).thenReturn("mentor");
        when(mentor.invoke(eq(exact), eq("context"), any())).thenReturn(RuntimeProtocol.object());
        assertThat(controller.invoke("context", board).path("ok").asBoolean()).isTrue();
        verify(mentor).invoke(eq(exact), eq("context"), any());
    }

    @Test
    void shouldKeepTheSameReceiptOnReplayAndSeparateDifferentBoardResults() {
        var first = new Binding(7, "mentor:4", 4, 1, "BOARD", run, UUID.randomUUID());
        var second = new Binding(7, "mentor:4", 4, 1, "BOARD", run, UUID.randomUUID());
        var body = RuntimeProtocol.object()
                .put("call", "a".repeat(64))
                .put("attempt", 1)
                .put("inputDigest", "b".repeat(64));
        var purchase = SessionOperations.attempt(first, body);
        assertThat(SessionOperations.attempt(first, body)).isEqualTo(purchase);
        assertThat(SessionOperations.attempt(second, body).run()).isNotEqualTo(purchase.run());
    }
}
