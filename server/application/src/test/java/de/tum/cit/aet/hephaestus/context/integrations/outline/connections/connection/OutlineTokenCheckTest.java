package de.tum.cit.aet.hephaestus.context.integrations.outline.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply.ThrottleException;
import de.tum.cit.aet.hephaestus.context.connections.integrations.TokenCheck.Answer;
import de.tum.cit.aet.hephaestus.context.connections.integrations.TokenCheck.Question;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.client.OutlineApiClient;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.client.OutlineApiClient.OutlineIdentity;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.client.OutlineClientFixture;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineApiException;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.credential.OutlineApiKeyClient;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import reactor.core.publisher.Mono;

@ExtendWith(MockitoExtension.class)
class OutlineTokenCheckTest extends BaseUnitTest {

    private static final String SERVER_URL = "https://outline.example.com";

    @Mock
    private OutlineApiKeyClient outline;

    private OutlineTokenCheck check;

    @BeforeEach
    void setUp() {
        check = new OutlineTokenCheck(outline);
    }

    private Answer check(@Nullable String team) {
        return check.check(new Question(SERVER_URL, "ol_new", team, List.of()));
    }

    @Test
    void refusesToConnectWhenOutlineDoesNotConfirmAnActiveAccount() {
        when(outline.validateToken(SERVER_URL, "ol_new")).thenReturn(new OutlineIdentity("team-1", "Acme", null));
        assertThat(check(null)).isInstanceOf(Answer.Unanswered.class);
    }

    @Test
    void shouldAcceptAKeyOfTheConnectedTeam() {
        when(outline.validateToken(SERVER_URL, "ol_new")).thenReturn(new OutlineIdentity("team-1", "Acme", "user-1"));

        assertThat(check("team-1")).isEqualTo(new Answer.Confirmed(new OutlineConfig(SERVER_URL, "team-1")));
    }

    @Test
    void shouldNameTheTeamOfAKeyForANewConnection() {
        when(outline.validateToken(SERVER_URL, "ol_new")).thenReturn(new OutlineIdentity("team-9", "Acme", "user-1"));

        assertThat(check(null)).isEqualTo(new Answer.Confirmed(new OutlineConfig(SERVER_URL, "team-9")));
    }

    @Test
    void shouldPassOnTheLimitOfOutlineAndNotBlameTheKey() {
        var until = Instant.parse("2026-12-22T12:00:00Z");
        when(outline.validateToken(SERVER_URL, "ol_new")).thenThrow(new ThrottleException(until));
        var limited = new Answer.Unanswered(
                "Outline limits requests and did not confirm this key", new ProviderReply.Throttled(until));

        assertThat(check("team-1")).isEqualTo(limited);
        assertThat(check(null)).isEqualTo(limited);
    }

    @Test
    void shouldRefuseAKeyOfAnotherTeam() {
        when(outline.validateToken(SERVER_URL, "ol_new")).thenReturn(new OutlineIdentity("team-2", "Other", "user-2"));

        assertThat(check("team-1"))
                .isEqualTo(
                        new Answer.Refused(
                                "This key belongs to another Outline workspace. Use a key of the connected Outline workspace."));
    }

    @ParameterizedTest
    @CsvSource({
        "401, Outline does not accept this key. Check that you copied all of it.",
        "403, Outline refused this key for reading. Give the key read access to the API.",
    })
    void shouldSayWhyOutlineRefusesAKey(int status, String reason) {
        outlineAnswers(status);

        assertThat(check("team-1")).isEqualTo(new Answer.Refused(reason));
        assertThat(check(null)).isEqualTo(new Answer.Refused(reason));
    }

    @ParameterizedTest
    @ValueSource(ints = {500, 503})
    void shouldNotBlameTheKeyWhenOutlineFails(int status) {
        outlineAnswers(status);

        assertThat(check("team-1")).isEqualTo(new Answer.Unanswered("Outline did not confirm this key"));
    }

    /** A connection that fails before an answer says nothing about the key. */
    @Test
    void shouldNotBlameTheKeyWhenOutlineDoesNotAnswer() {
        when(outline.validateToken(SERVER_URL, "ol_new")).thenThrow(new OutlineApiException("timed out"));

        assertThat(check(null)).isEqualTo(new Answer.Unanswered("Outline did not confirm this key"));
    }

    @Test
    void shouldLogThatTheInstanceDoesNotApproveTheAddress() {
        var client = OutlineClientFixture.client(request -> Mono.error(new AssertionError("sent")));

        assertThat(logOfTheCheck(client)).containsExactly("Outline key check failed: reason=ADDRESS_NOT_APPROVED");
    }

    @Test
    void shouldLogTheStatusAndNoTextOfOutline() {
        var client = outlineAt(HttpStatus.BAD_REQUEST, "private answer");

        assertThat(logOfTheCheck(client)).containsExactly("Outline key check failed: reason=HTTP 400");
    }

    @Test
    void shouldLogThatTheAnswerHasNoTeam() {
        var client = outlineAt(HttpStatus.OK, "{\"data\":{\"user\":{\"id\":\"private user\"}}}");

        assertThat(logOfTheCheck(client)).containsExactly("Outline key check failed: reason=NO_TEAM_IN_THE_ANSWER");
    }

    @Test
    void shouldLogTheKindOfAFailureWithoutAnAnswer() {
        var client = OutlineClientFixture.client(
                request -> Mono.error(new IllegalStateException("private address")), SERVER_URL);

        assertThat(logOfTheCheck(client)).containsExactly("Outline key check failed: reason=IllegalStateException");
    }

    private static OutlineApiClient outlineAt(HttpStatus status, String body) {
        return OutlineClientFixture.client(
                request -> Mono.just(ClientResponse.create(status)
                        .header(HttpHeaders.CONTENT_TYPE, "application/json")
                        .body(body)
                        .build()),
                SERVER_URL);
    }

    private static List<String> logOfTheCheck(OutlineApiKeyClient client) {
        Logger logger = (Logger) LoggerFactory.getLogger(OutlineTokenCheck.class);
        ListAppender<ILoggingEvent> lines = new ListAppender<>();
        lines.start();
        logger.addAppender(lines);
        try {
            assertThat(new OutlineTokenCheck(client).check(new Question(SERVER_URL, "ol_new", null, List.of())))
                    .isEqualTo(new Answer.Unanswered("Outline did not confirm this key"));
            return lines.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
        } finally {
            logger.detachAppender(lines);
        }
    }

    private void outlineAnswers(int status) {
        when(outline.validateToken(SERVER_URL, "ol_new"))
                .thenThrow(new OutlineApiException(
                        "Outline /api/auth.info failed",
                        WebClientResponseException.create(status, "refused", HttpHeaders.EMPTY, new byte[0], null)));
    }
}
