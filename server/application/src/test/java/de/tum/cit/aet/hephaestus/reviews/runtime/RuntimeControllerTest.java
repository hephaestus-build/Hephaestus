package de.tum.cit.aet.hephaestus.reviews.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

@Tag("unit")
class RuntimeControllerTest {
    private final ReviewOperations operations = mock(ReviewOperations.class);
    private final RuntimeController controller = new RuntimeController(operations);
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
}
