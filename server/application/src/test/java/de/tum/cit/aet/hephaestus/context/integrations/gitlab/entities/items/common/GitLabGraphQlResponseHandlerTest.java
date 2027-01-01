package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply.FailureKind;
import de.tum.cit.aet.hephaestus.platform.telemetry.logging.LogCapture;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.slf4j.LoggerFactory;
import org.springframework.graphql.ResponseError;
import org.springframework.graphql.client.ClientGraphQlResponse;

/** Sync services log the reply, so it must name the failure without quoting what GitLab wrote. */
@Tag("unit")
class GitLabGraphQlResponseHandlerTest {

    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final GitLabGraphQlResponseHandler handler = new GitLabGraphQlResponseHandler(meters);

    static Stream<Arguments> errors() {
        return Stream.of(
                Arguments.of("NOT_FOUND", new ProviderReply.NotFound(), "not_found"),
                Arguments.of("forbidden", new ProviderReply.Forbidden(), "forbidden"),
                Arguments.of("UNAUTHORIZED", new ProviderReply.Forbidden(), "forbidden"),
                Arguments.of("UNAUTHENTICATED", new ProviderReply.AuthLost(), "auth_error"),
                Arguments.of(
                        "MAX_COMPLEXITY_EXCEEDED",
                        new ProviderReply.Failed(
                                FailureKind.RESOURCE_LIMIT, "GraphQL resource limit: MAX_COMPLEXITY_EXCEEDED"),
                        "client_error"),
                Arguments.of(
                        "SOMETHING_NEW",
                        new ProviderReply.Failed("Unclassified GraphQL error: type=SOMETHING_NEW, errors=1"),
                        "unknown"),
                Arguments.of(
                        "private type canary!",
                        new ProviderReply.Failed("Unclassified GraphQL error: type=other, errors=1"),
                        "unknown"));
    }

    @ParameterizedTest
    @MethodSource("errors")
    void shouldEndTheListingAndCountTheErrorByItsType(String type, ProviderReply expected, String category) {
        try (LogCapture logs = new LogCapture(GitLabGraphQlResponseHandlerTest.class)) {
            var result = handler.handle(
                    answerWithError(type), "issues", LoggerFactory.getLogger(GitLabGraphQlResponseHandlerTest.class));

            assertThat(result.action()).isEqualTo(GitLabGraphQlResponseHandler.HandleResult.Action.ABORT);
            assertThat(result.reply()).isEqualTo(expected);
            assertThat(logs.messagesAtLeast(Level.WARN))
                    .singleElement()
                    .asString()
                    .doesNotContain("canary");
        }
        assertThat(count("category", category)).isOne();
        assertThat(count()).isOne();
    }

    @Test
    void shouldNotCountALimitThatTheClientHasCounted() {
        assertThat(handler.errorIn(answerWithError("RATE_LIMITED"))).isInstanceOf(ProviderReply.Throttled.class);

        assertThat(count()).isZero();
    }

    private double count(String... tags) {
        return meters.get("gitlab.sync.errors.total").tags(tags).counters().stream()
                .mapToDouble(Counter::count)
                .sum();
    }

    private static ClientGraphQlResponse answerWithError(String type) {
        ResponseError error = mock(ResponseError.class);
        when(error.getExtensions()).thenReturn(Map.of("code", type));
        when(error.getMessage()).thenReturn("The resource 'acme/private-repo-canary' does not exist.");
        ClientGraphQlResponse response = mock(ClientGraphQlResponse.class);
        when(response.getErrors()).thenReturn(List.of(error));
        return response;
    }
}
