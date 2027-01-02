package de.tum.cit.aet.hephaestus.mentoring.sessions.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.queries.VisibleWork;
import de.tum.cit.aet.hephaestus.mentoring.sessions.PersonalSessionOperations;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.OwnChecks;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.core.task.VirtualThreadTaskExecutor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.ServletServerHttpResponse;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyEmitter.DataWithMediaType;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Tag("unit")
class ConversationStreamsTest {
    private final JsonMapper json = new JsonMapper();
    private final PersonalSessionOperations operations = mock(PersonalSessionOperations.class);
    private final ConversationLinks links = new ConversationLinks(mock(OwnChecks.class), mock(VisibleWork.class));
    private final ConversationStreams streams = new ConversationStreams(
            new ConversationTimeline(operations, json, mock(ConversationSubjects.class), links),
            json,
            new VirtualThreadTaskExecutor());
    private final List<String> sent = new CopyOnWriteArrayList<>();
    private final JsonNode first = json.readTree("""
            {"id":"d5404395-f9e2-40fa-be68-2d318e14ce53","scopeEpoch":0,"position":3,"threads":[],"latestSeq":1,
             "activeTurns":[]}
            """);

    @BeforeEach
    void open() {
        streams.pause = Duration.ofMillis(1);
        streams.start();
    }

    private ConversationEventEmitter emitter() throws Exception {
        var emitter = mock(ConversationEventEmitter.class);
        when(emitter.awaitInstalled(any())).thenReturn(true);
        doAnswer(call -> {
                    Set<DataWithMediaType> frame = call.getArgument(0);
                    sent.add(frame.stream()
                            .map(part -> part.getData().toString())
                            .collect(Collectors.joining()));
                    return null;
                })
                .when(emitter)
                .send(anySet());
        return emitter;
    }

    private void answers(@Nullable ResponseStatusException last) {
        var reads = new int[1];
        when(operations.inspect(eq(11L), eq(7L), any())).thenAnswer(call -> {
            if (++reads[0] > ConversationStreams.QUIET_READS && last != null) throw last;
            return json.readTree("{\"position\":3}");
        });
    }

    /** The writer has its own thread, so the headers of the request have to be out before it can send. */
    @Test
    void shouldSendTheHeadersBeforeAnyEvent() {
        var servlet = new MockHttpServletResponse();
        var response = new ServletServerHttpResponse(servlet);
        response.getHeaders().set("X-Frame-Options", "DENY");

        mock(ConversationEventEmitter.class, Mockito.CALLS_REAL_METHODS).extendResponse(response);

        assertThat(servlet.isCommitted()).isTrue();
        assertThat(servlet.getHeader("X-Frame-Options")).isEqualTo("DENY");
        assertThat(servlet.getContentType()).startsWith(MediaType.TEXT_EVENT_STREAM_VALUE);
    }

    @Test
    void shouldKeepAQuietStreamOpenAndEndItWhenTheReaderLosesAccess() throws Exception {
        var refused = new ResponseStatusException(HttpStatus.FORBIDDEN);
        answers(refused);
        var emitter = emitter();
        streams.open(11, 7, "main", first, emitter);
        verify(emitter, timeout(5_000)).completeWithError(refused);
        assertThat(sent).hasSize(3);
        assertThat(sent.getFirst()).contains("event:snapshot");
        assertThat(sent.get(1)).contains("event:read");
        assertThat(sent.getLast()).contains("ping").doesNotContain("event:");
    }

    @Test
    void shouldLimitTheOpenPagesOfOnePersonAndOpenNoneWhileTheServerStops() throws Exception {
        answers(null);
        for (int page = 0; page < ConversationStreams.MAX_PER_PERSON; page++)
            streams.open(11, 7, "main", first, emitter());
        var more = emitter();
        assertThatThrownBy(() -> streams.open(11, 7, "main", first, more))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        failure -> assertThat(failure.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS));
        streams.stop();
        assertThatThrownBy(() -> streams.open(11, 7, "main", first, more))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        failure -> assertThat(failure.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
    }
}
