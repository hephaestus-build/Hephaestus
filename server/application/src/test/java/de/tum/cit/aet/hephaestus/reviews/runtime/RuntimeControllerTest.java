package de.tum.cit.aet.hephaestus.reviews.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.aimodels.runtime.RuntimePayments;
import de.tum.cit.aet.hephaestus.aimodels.runtime.SessionCallbacks;
import de.tum.cit.aet.hephaestus.aimodels.runtime.SessionCallbacks.Binding;
import de.tum.cit.aet.hephaestus.aimodels.runtime.TextCallbacks;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestTransactions;
import de.tum.cit.aet.hephaestus.reviews.spi.BoardTextRun;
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
    private final TextCallbacks texts = mock(TextCallbacks.class);
    private final TextCallbacks board = mock(TextCallbacks.class);
    private final RuntimeController controller = new RuntimeController(
            operations,
            new SessionOperations(List.of(mentor), mock(RuntimePayments.class), mock(ReviewRequestTransactions.class)),
            new TextOperations(texts, workspace -> ownTexts(workspace)));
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
    void shouldOnlyAcceptBoundedPausesOnARateRefusalWithoutUsage() {
        var body = JsonNodeFactory.instance
                .objectNode()
                .put("lease", "one")
                .put("end", "failed")
                .put("reason", "PROVIDER_FAILED")
                .put("cooldownMs", 5000);
        RuntimeProtocol.settlement(body);
        for (long invalid : new long[] {-1, 0, 2147483648L}) {
            body.put("cooldownMs", invalid);
            assertThatThrownBy(() -> RuntimeProtocol.settlement(body)).hasMessage("invalid");
        }
        body.put("cooldownMs", 5000).put("end", "uncertain");
        assertThatThrownBy(() -> RuntimeProtocol.settlement(body)).hasMessage("invalid");
        body.put("end", "failed").putObject("usage");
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

    private MockHttpServletRequest session(String owner, String audience, String principal) {
        var request = new MockHttpServletRequest();
        request.addHeader("X-Runtime-Workspace", "7");
        request.addHeader("X-Runtime-Owner", "session:" + owner);
        request.addHeader("X-Runtime-Principal", principal);
        request.addHeader("X-Runtime-Audience", audience);
        request.addHeader("X-Runtime-Generation", "1");
        request.setContent("""
            {"op":"profile","key":"1","workspace":"7","body":{"owner":{"kind":"session","address":"mentor:7/4"}}}
            """.getBytes(StandardCharsets.UTF_8));
        return request;
    }

    @Test
    void shouldServeAMentorOnlyInItsOwnWorkspaceAndForItsOwnPerson() throws IOException {
        when(mentor.kind()).thenReturn("mentor");
        for (var request : List.of(
                session("mentor:7/4", "PERSONAL", "account:3"),
                session("mentor:7/4", "PERSONAL", "system"),
                session("mentor:7/4", "PERSONAL", "account:04"),
                session("mentor:7/4", "OPERATIONAL", "account:4"),
                session("mentor:7/4", "BOARD", "account:4"),
                session("mentor:8/4", "PERSONAL", "account:4"),
                session("mentor:7/3", "PERSONAL", "account:3"),
                session("work:4", "PERSONAL", "account:4"))) {
            assertThat(controller.invoke("profile", request).path("reason").asString(""))
                    .isEqualTo("denied");
        }
        verify(mentor, never()).invoke(any(), any(), any());
        verifyNoInteractions(operations);

        var binding = new Binding(7, "session:mentor:7/4", 4, 1, "PERSONAL");
        when(mentor.invoke(eq(binding), eq("profile"), any())).thenReturn(RuntimeProtocol.object());
        assertThat(controller
                        .invoke("profile", session("mentor:7/4", "PERSONAL", "account:4"))
                        .path("ok")
                        .asBoolean())
                .isTrue();
    }

    private MockHttpServletRequest instance(
            String owner, String principal, String audience, String generation, String op, String body) {
        var request = new MockHttpServletRequest();
        request.addHeader("X-Runtime-Workspace", "instance");
        request.addHeader("X-Runtime-Owner", owner);
        request.addHeader("X-Runtime-Principal", principal);
        request.addHeader("X-Runtime-Audience", audience);
        request.addHeader("X-Runtime-Generation", generation);
        request.setContent("""
                {"op":"%s","key":"1","workspace":"instance","body":%s}
                """.formatted(op, body).getBytes(StandardCharsets.UTF_8));
        return request;
    }

    private static final String ASKED = "a".repeat(64);

    private static final String END = """
            {"run":"draft:1","position":1,"kind":"text","asked":"%s","state":"finished","text":"An answer"}""".formatted(ASKED);

    @Test
    void shouldTakeTheScopeOfTheInstanceOnlyFromATextRunOfTheSystem() throws IOException {
        for (var refused : List.of(
                instance("run:draft:1", "account:4", "OPERATIONAL", "1", "record", END),
                instance("run:draft:1", "system", "PERSONAL", "1", "record", END),
                instance("run:draft:1", "system", "OPERATIONAL", "2", "record", END),
                instance("mentor:4", "system", "OPERATIONAL", "1", "record", END),
                instance("run:draft:2", "system", "OPERATIONAL", "1", "record", END)))
            assertThat(controller.invoke("record", refused).path("reason").asString(""))
                    .isEqualTo("denied");
        for (String op : List.of("close", "read", "context"))
            assertThat(controller
                            .invoke(op, instance("run:draft:1", "system", "OPERATIONAL", "1", op, """
                                    {"run":"draft:1","owner":{"kind":"run","id":"draft:1"}}"""))
                            .path("ok")
                            .asBoolean())
                    .isFalse();
        verifyNoInteractions(texts, operations, mentor);

        var accepted =
                controller.invoke("record", instance("run:draft:1", "system", "OPERATIONAL", "1", "record", END));
        assertThat(accepted.at("/value/position").intValue()).isEqualTo(1);
        verify(texts).ended("draft:1", ASKED, "An answer", null);
    }

    @Test
    void shouldEndATextRunWithoutTheAnswerThatTheDatabaseCannotStore() throws IOException {
        for (String text : List.of("", "A\\u0000B"))
            controller.invoke(
                    "record",
                    instance("run:draft:1", "system", "OPERATIONAL", "1", "record", END.replace("An answer", text)));
        verify(texts, times(2)).ended("draft:1", ASKED, null, "INVALID_ANSWER");
        controller.invoke(
                "record", instance("run:draft:1", "system", "OPERATIONAL", "1", "record", """
                {"run":"draft:1","position":1,"kind":"text","asked":"%s","state":"failed","reason":"TIME_LIMIT"}""".formatted(ASKED)));
        verify(texts).ended("draft:1", ASKED, null, "TIME_LIMIT");
    }

    /** The workspace of the headers, never a value of the body, chooses the owner of the run. */
    @Test
    void shouldGiveABoardTextOnlyToItsOwnWorkspace() throws IOException {
        var text = new BoardTextRun(run, 1).id();
        for (var refused : List.of(
                board("8", text, "system", "OPERATIONAL", "7"),
                board("7", text, "account:4", "OPERATIONAL", "7"),
                board("7", text, "system", "BOARD", "7"),
                board("7", new BoardTextRun(run, 2).id(), "system", "OPERATIONAL", "7", text)))
            assertThat(controller.invoke("record", refused).path("reason").asString(""))
                    .isEqualTo("denied");
        verifyNoInteractions(texts, board, operations);

        assertThat(controller
                        .invoke("record", board("7", text, "system", "OPERATIONAL", "7"))
                        .at("/value/position")
                        .intValue())
                .isEqualTo(1);
        verify(board).ended(text, ASKED, "An answer", null);
        verifyNoInteractions(texts, operations);
    }

    private TextCallbacks ownTexts(long workspace) {
        assertThat(workspace).isEqualTo(7);
        return board;
    }

    private MockHttpServletRequest board(
            String header, String run, String principal, String audience, String workspace) {
        return board(header, run, principal, audience, workspace, run);
    }

    private MockHttpServletRequest board(
            String header, String run, String principal, String audience, String workspace, String recorded) {
        var request = new MockHttpServletRequest();
        request.addHeader("X-Runtime-Workspace", header);
        request.addHeader("X-Runtime-Owner", "run:" + run);
        request.addHeader("X-Runtime-Principal", principal);
        request.addHeader("X-Runtime-Audience", audience);
        request.addHeader("X-Runtime-Generation", "1");
        request.setContent(
                """
                {"op":"record","key":"1","workspace":"%s","body":%s}
                """.formatted(workspace, END.replace("draft:1", recorded)).getBytes(StandardCharsets.UTF_8));
        return request;
    }

    @Test
    void shouldGiveARepeatedModelCallTheSamePurchaseAndEachSessionItsOwn() {
        var body = RuntimeProtocol.object()
                .put("call", "a".repeat(64))
                .put("attempt", 1)
                .put("inputDigest", "b".repeat(64));
        var first = new Binding(7, "session:mentor:7/4", 4, 1, "PERSONAL");
        var purchase = SessionOperations.attempt(first, body);
        assertThat(SessionOperations.attempt(first, body)).isEqualTo(purchase);
        assertThat(SessionOperations.attempt(new Binding(7, "session:mentor:7/5", 5, 1, "PERSONAL"), body)
                        .run())
                .isNotEqualTo(purchase.run());
        assertThat(SessionOperations.attempt(first, body.deepCopy().put("attempt", 2)))
                .isNotEqualTo(purchase);
    }

    @Test
    void shouldKeepTheFirstCauseOfACallAndNeverThePersonWhoAsked() {
        var asked = RuntimeProtocol.object();
        var cause =
                asked.putObject("cause").put("source", "person").put("id", "4").put("at", "2026-12-30T10:00:00Z");
        assertThatThrownBy(() -> SessionOperations.cause(asked)).hasMessage("invalid");
        cause.put("root", "request");
        assertThat(SessionOperations.cause(asked))
                .isEqualTo(RuntimeProtocol.object().put("source", "person").put("root", "request"));

        var event = RuntimeProtocol.object();
        event.putObject("cause").put("source", "event").put("id", "wake").put("at", "2026-12-30T10:00:00Z");
        assertThat(SessionOperations.cause(event))
                .isEqualTo(RuntimeProtocol.object().put("source", "event").put("root", "wake"));
    }
}
