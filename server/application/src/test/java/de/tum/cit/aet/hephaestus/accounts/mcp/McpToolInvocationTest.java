package de.tum.cit.aet.hephaestus.accounts.mcp;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.auth.mcp.McpCallGrant;
import de.tum.cit.aet.hephaestus.platform.errors.ProblemType;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.modelcontextprotocol.spec.McpSchema;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.context.support.StaticApplicationContext;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

/**
 * A tool runs only under a grant that holds the scope that the tool names, whatever the request filters let through
 * (ADR 0110 decision 14): the tool invocation checks the grant that the grant guard left on the request.
 */
@Tag("unit")
class McpToolInvocationTest {

    private final AtomicInteger calls = new AtomicInteger();
    private final AtomicInteger uses = new AtomicInteger();
    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final McpTool write = new ChangeSomething(() -> {
        calls.incrementAndGet();
        return McpTools.result(Map.of());
    });

    @McpToolFor(controller = Object.class, method = "change", scope = McpScope.PRACTICES_WRITE)
    private record ChangeSomething(Supplier<McpSchema.CallToolResult> work) implements McpTool {
        @Override
        public McpSchema.Tool definition() {
            return McpTools.writeTool(
                    JsonMapper.builder().build(),
                    new McpTools.Text("change_something", "Change something", "Changes something."),
                    McpTools.NO_INPUT,
                    "{\"type\": \"object\"}",
                    McpTools.Effect.CHANGES);
        }

        @Override
        public McpSchema.CallToolResult call(Map<String, Object> arguments) {
            return work.get();
        }
    }

    @AfterEach
    void clearTheRequest() {
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    void shouldRefuseAWriteToolWithoutRunningItWhenTheGrantOnlyReads() {
        onRequest(new McpCallGrant(1L, UUID.randomUUID(), Set.of(McpScope.PRACTICES_READ), null));

        var result = invoke();

        assertThat(result.isError()).isTrue();
        assertThat(problem(result)).containsEntry("type", "about:blank").containsEntry("status", 403);
        assertThat(calls).hasValue(0);
        assertThat(uses).as("a refused call is not a use").hasValue(0);
        assertCounted(0, 1, 0);
    }

    @Test
    void shouldRefuseAWriteToolWithoutRunningItWhenNoGrantWasChecked() {
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(new MockHttpServletRequest()));

        var result = invoke();

        assertThat(result.isError()).isTrue();
        assertThat(calls).hasValue(0);
    }

    @Test
    void shouldRunAWriteToolWhenTheGrantMayWrite() {
        onRequest(new McpCallGrant(1L, UUID.randomUUID(), Set.of(McpScope.PRACTICES_WRITE), null));

        var result = invoke();

        assertThat(result.isError()).isNotEqualTo(true);
        assertThat(calls).hasValue(1);
        assertThat(uses).as("a call that succeeds records the grant's use").hasValue(1);
        assertCounted(1, 0, 0);
    }

    /** Spring matches an advice handler by an exception's cause, so the handler must get the cause. */
    @Test
    void shouldAnswerWithTheReasonOfTheHandlerThatMatchesTheCause() {
        onRequest(new McpCallGrant(1L, UUID.randomUUID(), Set.of(McpScope.PRACTICES_WRITE), null));

        var result =
                invokeThrowing(new IllegalArgumentException("wrapped", new ConflictingChange()), ConflictAdvice.class);

        assertThat(result.isError()).isTrue();
        assertThat(((McpSchema.TextContent) result.content().getFirst()).text()).isEqualTo("Someone changed it first.");
        assertThat(problem(result))
                .containsEntry("type", ProblemType.CHANGED_SINCE_SHOWN.uri().toString())
                .containsEntry("status", 409)
                .containsEntry("title", "Changed")
                .containsEntry("detail", "Someone changed it first.")
                .containsEntry("currentVersionId", "v2");
        // A client that checks structured content against the output schema would throw the refusal away.
        assertThat(result.structuredContent()).isNull();
        assertThat(uses).as("a call that its handler refuses is not a use").hasValue(0);
        assertCounted(0, 1, 0);
    }

    /** The advice that names the cause comes first here, as the package names of two advices can put it. */
    @Test
    void shouldAnswerWithTheReasonOfTheThrownExceptionWhateverCausedIt() {
        onRequest(new McpCallGrant(1L, UUID.randomUUID(), Set.of(McpScope.PRACTICES_WRITE), null));

        var result =
                invokeThrowing(new StaleForm(new ConflictingChange()), ConflictAdvice.class, StaleFormAdvice.class);

        assertThat(((McpSchema.TextContent) result.content().getFirst()).text()).isEqualTo("Load the form again.");
    }

    @Test
    void shouldRecordNoUseWhenTheRoleRefusesTheTool() {
        onRequest(new McpCallGrant(1L, UUID.randomUUID(), Set.of(McpScope.PRACTICES_WRITE), null));

        var result = invokeThrowing(new AccessDeniedException("not an admin"));

        assertThat(result.isError()).isTrue();
        assertThat(problem(result)).containsEntry("type", "about:blank").containsEntry("status", 403);
        assertThat(uses).hasValue(0);
        assertCounted(0, 1, 0);
    }

    @Test
    void shouldRecordNoUseWhenTheToolFails() {
        onRequest(new McpCallGrant(1L, UUID.randomUUID(), Set.of(McpScope.PRACTICES_WRITE), null));

        var result = invokeThrowing(new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "table practice"));

        assertThat(result.isError()).isTrue();
        assertThat(problem(result))
                .as("a server error names nothing internal")
                .isEqualTo(Map.of(
                        "type",
                        "about:blank",
                        "status",
                        500,
                        "title",
                        "Internal Server Error",
                        "detail",
                        "The tool failed. Try again later."));
        assertThat(uses).hasValue(0);
        assertCounted(0, 0, 1);
    }

    @Test
    void shouldKeepTheTypeOfAConflictThatAServiceThrows() {
        onRequest(new McpCallGrant(1L, UUID.randomUUID(), Set.of(McpScope.PRACTICES_WRITE), null));

        var result = invokeThrowing(ProblemType.PRACTICE_NOT_A_DRAFT.conflict("In use.", null));

        assertThat(((McpSchema.TextContent) result.content().getFirst()).text()).isEqualTo("In use.");
        assertThat(problem(result))
                .containsEntry("type", ProblemType.PRACTICE_NOT_A_DRAFT.uri().toString())
                .containsEntry("status", 409)
                .containsEntry("detail", "In use.");
    }

    @Test
    void shouldAnswerABadRequestWithoutRunningTheToolWhenTheInputSchemaRefusesTheArguments() {
        onRequest(new McpCallGrant(1L, UUID.randomUUID(), Set.of(McpScope.PRACTICES_WRITE), null));

        var result = invoke(Map.of("unknown", "value"));

        assertThat(result.isError()).isTrue();
        assertThat(((McpSchema.TextContent) result.content().getFirst()).text()).contains("unknown");
        assertThat(problem(result)).containsEntry("type", "about:blank").containsEntry("status", 400);
        assertThat(calls).hasValue(0);
    }

    @Test
    void shouldRefuseTheMissingScopeBeforeItChecksTheArguments() {
        onRequest(new McpCallGrant(1L, UUID.randomUUID(), Set.of(McpScope.PRACTICES_READ), null));

        var result = invoke(Map.of("unknown", "value"));

        assertThat(problem(result)).containsEntry("status", 403);
        assertThat(calls).hasValue(0);
    }

    /** The tool's change is committed, so a failure to record the use must not report the call as refused. */
    @Test
    void shouldAnswerWithTheToolResultWhenRecordingTheUseFails() {
        onRequest(new McpCallGrant(1L, UUID.randomUUID(), Set.of(McpScope.PRACTICES_WRITE), null));
        var context = new StaticApplicationContext();
        context.refresh();

        var result = McpServerConfiguration.invoke(
                write,
                new McpToolScopes(List.of(write)),
                new McpSchema.CallToolRequest("change_something", Map.of(), Map.of()),
                new McpRefusals(context),
                new McpToolMetrics(registry, List.of(write)),
                () -> {
                    throw new IllegalStateException("lock timeout");
                });

        assertThat(result.isError()).isNotEqualTo(true);
        assertThat(calls).hasValue(1);
    }

    private McpSchema.CallToolResult invokeThrowing(RuntimeException refusal, Class<?>... advices) {
        McpTool throwing = new ChangeSomething(() -> {
            throw refusal;
        });
        var context = new StaticApplicationContext();
        for (var advice : advices) context.registerSingleton(advice.getSimpleName(), advice);
        context.refresh();
        return McpServerConfiguration.invoke(
                throwing,
                new McpToolScopes(List.of(throwing)),
                new McpSchema.CallToolRequest("change_something", Map.of(), Map.of()),
                new McpRefusals(context),
                new McpToolMetrics(registry, List.of(throwing)),
                uses::incrementAndGet);
    }

    static final class ConflictingChange extends RuntimeException {
        private static final long serialVersionUID = 1L;
    }

    @RestControllerAdvice
    static final class ConflictAdvice {
        @ExceptionHandler(ConflictingChange.class)
        ProblemDetail conflict(ConflictingChange exception) {
            var problem = ProblemType.CHANGED_SINCE_SHOWN.problem(
                    HttpStatus.CONFLICT, "Changed", "Someone changed it first.");
            problem.setProperty("currentVersionId", "v2");
            return problem;
        }
    }

    static final class StaleForm extends RuntimeException {
        private static final long serialVersionUID = 1L;

        StaleForm(Throwable cause) {
            super(cause);
        }
    }

    @RestControllerAdvice
    static final class StaleFormAdvice {
        @ExceptionHandler(StaleForm.class)
        ProblemDetail stale(StaleForm exception) {
            return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, "Load the form again.");
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> problem(McpSchema.CallToolResult refusal) {
        return (Map<String, Object>) Objects.requireNonNull(refusal.meta().get(McpServerConfiguration.PROBLEM_META));
    }

    private McpSchema.CallToolResult invoke() {
        return invoke(Map.of());
    }

    private McpSchema.CallToolResult invoke(Map<String, Object> arguments) {
        var context = new StaticApplicationContext();
        context.refresh();
        return McpServerConfiguration.invoke(
                write,
                new McpToolScopes(List.of(write)),
                new McpSchema.CallToolRequest("change_something", arguments, Map.of()),
                new McpRefusals(context),
                new McpToolMetrics(registry, List.of(write)),
                uses::incrementAndGet);
    }

    /** The registry belongs to the test: in a running application every client counts on the same meters. */
    private void assertCounted(double ok, double refused, double failed) {
        assertThat(calls("ok")).as("ok").isEqualTo(ok);
        assertThat(calls("refused")).as("refused").isEqualTo(refused);
        assertThat(calls("failed")).as("failed").isEqualTo(failed);
    }

    private double calls(String outcome) {
        return registry.get("mcp.tool.calls")
                .tags("tool", "change_something", "outcome", outcome)
                .counter()
                .count();
    }

    private static void onRequest(McpCallGrant grant) {
        var request = new MockHttpServletRequest();
        request.setAttribute(McpCallGrant.ATTRIBUTE, grant);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }
}
