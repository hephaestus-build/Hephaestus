package de.tum.cit.aet.hephaestus.context.integrations.slack.connections.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.slack.api.Slack;
import com.slack.api.methods.MethodsClient;
import com.slack.api.methods.request.chat.ChatDeleteRequest;
import com.slack.api.methods.request.chat.ChatPostMessageRequest;
import de.tum.cit.aet.hephaestus.context.connections.integrations.calls.ProviderLimits;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackCalls;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackCalls.Call;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackCalls.NotAdmitted;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.client.SlackTransport.Caller;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.client.SlackTransport.Use;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.credential.SlackTokenAnswer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.IOException;
import java.net.ProtocolException;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;
import mockwebserver3.Dispatcher;
import mockwebserver3.MockResponse;
import mockwebserver3.MockWebServer;
import mockwebserver3.RecordedRequest;
import mockwebserver3.SocketEffect;
import okhttp3.FormBody;
import okhttp3.MultipartBody;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Named;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

@Tag("unit")
class SlackTransportTest {

    private static final String TOKEN = "xoxb-test";
    private static final ChatPostMessageRequest POST =
            ChatPostMessageRequest.builder().channel("C123").text("message").build();
    private static final ChatDeleteRequest DELETE =
            ChatDeleteRequest.builder().channel("C123").ts("100.000001").build();
    private static final MockResponse OK = new MockResponse.Builder()
            .addHeader("Content-Type", "application/json")
            .body("{\"ok\":true}")
            .build();

    private final List<SlackTokenAnswer> answers = new ArrayList<>();
    private MockWebServer slackApi;
    private Slack slack;

    @BeforeEach
    void setUp() throws Exception {
        slackApi = new MockWebServer();
        slackApi.start();
        slackApi.enqueue(OK);
        slack = SlackTransport.create(new SlackProperties(slackApi.url("/").toString()));
    }

    @AfterEach
    void tearDown() throws Exception {
        try {
            slack.close();
        } finally {
            slackApi.close();
        }
    }

    private MethodsClient under(Use use) {
        var limits =
                new SlackLimits(new ProviderLimits(Clock.systemUTC()), new SimpleMeterRegistry(), Clock.systemUTC());
        var caller = new Caller("T1", TOKEN, answers::add);
        return SlackTransport.under(slack, limits, caller, use, SlackCalls.LONGEST_CALL)
                .methods();
    }

    @Test
    void shouldCallSlackAtTheConfiguredApiBase() {
        assertThat(SlackTransport.configOf(new SlackProperties(SlackProperties.SLACK))
                        .getMethodsEndpointUrlPrefix())
                .isEqualTo("https://slack.com/api/");
        assertThat(SlackTransport.configOf(new SlackProperties("http://slack.fake:8080/"))
                        .getMethodsEndpointUrlPrefix())
                .isEqualTo("http://slack.fake:8080/api/");
    }

    @Test
    void shouldGiveItsOwnSlackClientACallDeadlineAndLeaveTheSharedClientUnchanged() {
        assertThat(slack.getHttpClient().getOkHttpClient().callTimeoutMillis())
                .isEqualTo(Math.toIntExact(SlackCalls.LONGEST_CALL.toMillis()));
        assertThat(Slack.getInstance().getHttpClient().getOkHttpClient().callTimeoutMillis())
                .isZero();
        assertThat(Slack.getInstance().getConfig().getHttpClientCallTimeoutMillis())
                .isNull();
    }

    @Test
    void shouldPutTheTokenOnACallThatNamesNone() throws Exception {
        assertThat(under(new Use.Read())
                        .usersInfo(request -> request.user("U1"))
                        .isOk())
                .isTrue();

        assertThat(slackApi.takeRequest().getHeaders().values("Authorization")).containsExactly("Bearer " + TOKEN);
    }

    static Stream<Arguments> callsWithATokenOfTheirOwn() {
        String own = "xoxb-own";
        Named<Call<?>> read = Named.of(
                "typed read",
                methods -> methods.usersInfo(request -> request.user("U1").token(own)));
        Named<Call<?>> write = Named.of(
                "typed write",
                methods -> methods.conversationsJoin(
                        request -> request.channel("C1").token(own)));
        return Stream.concat(
                Stream.of(Arguments.of(new Use.Read(), read), Arguments.of(new Use.Write(), write)),
                Stream.concat(
                        rawCallsWithAToken(own, "users.info").map(call -> Arguments.of(new Use.Read(), call)),
                        rawCallsWithAToken(own, "conversations.join")
                                .map(call -> Arguments.of(new Use.Write(), call))));
    }

    private static Stream<Named<Call<?>>> rawCallsWithAToken(String own, String method) {
        return Stream.of(
                Named.of("header", methods -> methods.runPostFormWithToken(form(), method, own)),
                Named.of("form", methods -> methods.runPostForm(form().add("token", own), method)),
                Named.of("address", methods -> methods.runPostForm(form(), method + "?token=" + own)),
                Named.of(
                        "multipart",
                        methods -> methods.runPostMultipart(
                                new MultipartBody.Builder().addFormDataPart("token", own), method, null)));
    }

    private static FormBody.Builder form() {
        return new FormBody.Builder();
    }

    @ParameterizedTest
    @MethodSource("callsWithATokenOfTheirOwn")
    void shouldRefuseACallThatNamesATokenOfItsOwn(Use use, Call<?> call) {
        assertThatThrownBy(() -> call.on(under(use)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("A call names no token of its own");
        assertThat(slackApi.getRequestCount()).isZero();
        assertThat(answers).isEmpty();
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "{\"ok\":true,\"channels\":[{\"error\":\"token_revoked\"}]} | ACCEPTED",
                "{\"ok\":false,\"error\":\"token_revoked\"} | ENDED",
                "{\"ok\":false,\"needed\":{\"error\":\"x\"},\"error\":\"account_inactive\"} | ENDED",
                "{\"ok\":false,\"error\":\"invalid_auth\"} | REFUSED",
                "{\"ok\":false,\"error\":\"channel_not_found\"} | OTHER",
                "{\"ok\":false} | OTHER",
                "{\"ok\":fal | OTHER",
                "[] | OTHER"
            })
    void shouldReadWhatAnAnswerSaysAboutTheToken(String body, SlackTokenAnswer expected) throws Exception {
        answerNext(body);

        under(new Use.Write()).runPostForm(new FormBody.Builder(), "team.info").close();

        assertThat(answers).containsExactly(expected);
    }

    @Test
    void shouldLeaveALongAnswerWholeForTheCaller() throws Exception {
        String name = "n".repeat(20_000);
        answerNext("{\"ok\":true,\"team\":{\"name\":\"" + name + "\"}}");

        var response = under(new Use.Write()).teamInfo(request -> request);

        assertThat(response.getTeam().getName()).isEqualTo(name);
        assertThat(answers).containsExactly(SlackTokenAnswer.ACCEPTED);
    }

    /** Replaces the answer that each test starts with. */
    private void answerNext(String body) {
        slackApi.setDispatcher(new Dispatcher() {
            @Override
            public MockResponse dispatch(RecordedRequest request) {
                return new MockResponse.Builder()
                        .addHeader("Content-Type", "application/json")
                        .body(body)
                        .build();
            }
        });
    }

    @Test
    void shouldRefuseAPostAndADeleteWithoutAnAdmission() {
        assertThatThrownBy(() -> under(new Use.Write()).chatPostMessage(POST)).isInstanceOf(NotAdmitted.class);
        assertThatThrownBy(() -> under(new Use.Write()).chatDelete(DELETE)).isInstanceOf(NotAdmitted.class);
        assertThatThrownBy(() -> slack.methods(TOKEN).chatPostMessage(POST)).isInstanceOf(NotAdmitted.class);

        assertThat(slackApi.getRequestCount()).isZero();
        assertThat(answers).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"chat.postMessage", "chat%2EpostMessage"})
    void shouldRefuseRawPostWithoutAdmission(String method) {
        var form = new FormBody.Builder().add("channel", "C123").add("text", "message");

        assertThatThrownBy(
                        () -> under(new Use.Write()).runPostForm(form, method).close())
                .isInstanceOf(NotAdmitted.class);
        assertThat(slackApi.getRequestCount()).isZero();
    }

    @Test
    void shouldRefusePostWhenAdmissionIsDenied() {
        assertThatThrownBy(() -> under(new Use.AdmittedWrite(() -> false)).chatPostMessage(POST))
                .isInstanceOf(NotAdmitted.class);
        assertThat(slackApi.getRequestCount()).isZero();
    }

    @Test
    void shouldSendAtMostOneWriteWithAnAdmission() throws Exception {
        var methods = under(new Use.AdmittedWrite(() -> true));

        assertThat(methods.chatPostMessage(POST).isOk()).isTrue();
        assertThatThrownBy(() -> methods.chatDelete(DELETE)).isInstanceOf(ProtocolException.class);
        assertThat(slackApi.getRequestCount()).isOne();
    }

    @Test
    void shouldNotAskAgainAfterAnAdmissionWasRefused() {
        var answer = new AtomicBoolean();
        var methods = under(new Use.AdmittedWrite(() -> answer.getAndSet(true)));

        assertThatThrownBy(() -> methods.chatPostMessage(POST)).isInstanceOf(NotAdmitted.class);
        assertThatThrownBy(() -> methods.chatPostMessage(POST)).isInstanceOf(ProtocolException.class);
        assertThat(slackApi.getRequestCount()).isZero();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {"chat.postEphemeral", "conversations.join", "views.publish", "chat.postMessage", "team.info"})
    void shouldRefuseAMethodThatIsNoKnownReadAsARead(String method) {
        assertThatThrownBy(() -> under(new Use.Read())
                        .runPostForm(new FormBody.Builder(), method)
                        .close())
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(slackApi.getRequestCount()).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"chat.postEphemeral", "conversations.join", "views.publish", "users.info"})
    void shouldSendARequestOnceWhenTheConnectionBreaksAfterIt(String method) throws Exception {
        // OkHttp would repeat a request on a connection that already carried one.
        under(new Use.Read()).authTest(request -> request);
        slackApi.enqueue(new MockResponse.Builder()
                .onResponseStart(new SocketEffect.CloseSocket())
                .build());
        slackApi.enqueue(OK);

        assertThatThrownBy(() -> under(new Use.Write())
                        .runPostForm(new FormBody.Builder(), method)
                        .close())
                .isInstanceOf(IOException.class);

        assertThat(slackApi.takeRequest().getUrl().encodedPath()).isEqualTo("/api/auth.test");
        assertThat(slackApi.getRequestCount() - 1).isOne();
    }
}
