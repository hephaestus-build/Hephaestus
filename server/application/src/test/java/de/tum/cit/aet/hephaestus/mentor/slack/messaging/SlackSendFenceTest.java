package de.tum.cit.aet.hephaestus.mentor.slack.messaging;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.slack.api.Slack;
import com.slack.api.SlackConfig;
import com.slack.api.methods.MethodsCompletionException;
import com.slack.api.methods.request.chat.ChatDeleteRequest;
import com.slack.api.methods.request.chat.ChatPostMessageRequest;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackTokenAnswer;
import java.net.ProtocolException;
import java.util.ArrayList;
import mockwebserver3.Dispatcher;
import mockwebserver3.MockResponse;
import mockwebserver3.MockWebServer;
import mockwebserver3.RecordedRequest;
import mockwebserver3.SocketEffect;
import okhttp3.FormBody;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

@Tag("unit")
class SlackSendFenceTest {

    private static final String TOKEN = "xoxb-test";
    private static final ChatPostMessageRequest POST =
            ChatPostMessageRequest.builder().channel("C123").text("message").build();
    private static final ChatDeleteRequest DELETE =
            ChatDeleteRequest.builder().channel("C123").ts("100.000001").build();
    private static final MockResponse OK = new MockResponse.Builder()
            .addHeader("Content-Type", "application/json")
            .body("{\"ok\":true}")
            .build();

    private MockWebServer slackApi;
    private Slack slack;

    @BeforeEach
    void setUp() throws Exception {
        slackApi = new MockWebServer();
        slackApi.start();
        slackApi.enqueue(OK);
        SlackConfig config = new SlackConfig();
        config.setHttpClientCallTimeoutMillis(5000);
        config.setMethodsEndpointUrlPrefix(slackApi.url("/api/").toString());
        config.getMethodsConfig().setStatsEnabled(false);
        slack = SlackSendFence.client(config);
    }

    @AfterEach
    void tearDown() throws Exception {
        SlackSendFence.ADMISSION.remove();
        try {
            slack.close();
        } finally {
            slackApi.close();
        }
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
        var answers = new ArrayList<SlackTokenAnswer>();
        answerNext(body);

        SlackSendFence.reporting(slack, answers::add)
                .methods(TOKEN)
                .runPostFormWithToken(new FormBody.Builder(), "team.info", TOKEN)
                .close();

        assertThat(answers).containsExactly(expected);
    }

    @Test
    void shouldLeaveALongAnswerWholeForTheCaller() throws Exception {
        var answers = new ArrayList<SlackTokenAnswer>();
        String name = "n".repeat(20_000);
        answerNext("{\"ok\":true,\"team\":{\"name\":\"" + name + "\"}}");

        var response =
                SlackSendFence.reporting(slack, answers::add).methods(TOKEN).teamInfo(request -> request);

        assertThat(response.getTeam().getName()).isEqualTo(name);
        assertThat(answers).containsExactly(SlackTokenAnswer.ACCEPTED);
    }

    @Test
    void shouldKeepTheFenceUnderATokenClient() {
        var answers = new ArrayList<SlackTokenAnswer>();

        assertThatThrownBy(() -> SlackSendFence.reporting(slack, answers::add)
                        .methods(TOKEN)
                        .chatPostMessage(POST))
                .isInstanceOf(SlackSendFence.NotAdmitted.class);

        assertThat(slackApi.getRequestCount()).isZero();
        assertThat(answers).isEmpty();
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
    void shouldRefuseSdkPostWithoutAdmission() {
        assertThatThrownBy(() -> slack.methods(TOKEN).chatPostMessage(POST))
                .isInstanceOf(SlackSendFence.NotAdmitted.class);
        assertThat(slackApi.getRequestCount()).isZero();
    }

    @Test
    void shouldRefuseAsyncPostWhenAdmissionIsOnTheCallingThread() throws InterruptedException {
        slackApi.enqueue(OK);
        SlackSendFence.ADMISSION.set(new SlackSendFence.Admission(SlackSendFence.Write.POST, () -> true));

        assertThatThrownBy(() -> slack.methodsAsync(TOKEN).chatPostMessage(POST).get(5, SECONDS))
                .cause()
                .isInstanceOfSatisfying(
                        MethodsCompletionException.class,
                        failure -> assertThat(failure.getIoException()).isInstanceOf(SlackSendFence.NotAdmitted.class));
        // The async SDK resolves the team with auth.test before it schedules the post.
        assertThat(slackApi.getRequestCount()).isOne();
        assertThat(slackApi.takeRequest().getUrl().encodedPath()).isEqualTo("/api/auth.test");
    }

    @ParameterizedTest
    @ValueSource(strings = {"chat.postMessage", "chat%2EpostMessage"})
    void shouldRefuseRawPostWithoutAdmission(String method) {
        var form = new FormBody.Builder().add("channel", "C123").add("text", "message");

        assertThatThrownBy(() -> slack.methods(TOKEN)
                        .runPostFormWithToken(form, method, TOKEN)
                        .close())
                .isInstanceOf(SlackSendFence.NotAdmitted.class);
        assertThat(slackApi.getRequestCount()).isZero();
    }

    @Test
    void shouldRefusePostWhenAdmissionIsDenied() {
        SlackSendFence.ADMISSION.set(new SlackSendFence.Admission(SlackSendFence.Write.POST, () -> false));

        assertThatThrownBy(() -> slack.methods(TOKEN).chatPostMessage(POST))
                .isInstanceOf(SlackSendFence.NotAdmitted.class);
        assertThat(slackApi.getRequestCount()).isZero();
    }

    @Test
    void shouldSendAtMostOnePostWithAnAdmission() throws Exception {
        SlackSendFence.ADMISSION.set(new SlackSendFence.Admission(SlackSendFence.Write.POST, () -> true));

        assertThat(slack.methods(TOKEN).chatPostMessage(POST).isOk()).isTrue();
        assertThatThrownBy(() -> slack.methods(TOKEN).chatPostMessage(POST)).isInstanceOf(ProtocolException.class);
        assertThat(slackApi.getRequestCount()).isOne();
    }

    @Test
    void shouldRefuseSdkDeleteWithoutAdmission() {
        assertThatThrownBy(() -> slack.methods(TOKEN).chatDelete(DELETE))
                .isInstanceOf(SlackSendFence.NotAdmitted.class);
        assertThat(slackApi.getRequestCount()).isZero();
    }

    @Test
    void shouldRefuseADeleteUnderAnAdmissionForAPost() {
        SlackSendFence.ADMISSION.set(new SlackSendFence.Admission(SlackSendFence.Write.POST, () -> true));

        assertThatThrownBy(() -> slack.methods(TOKEN).chatDelete(DELETE))
                .isInstanceOf(SlackSendFence.NotAdmitted.class);
        assertThat(slackApi.getRequestCount()).isZero();
    }

    @Test
    void shouldSendAtMostOneDeleteWithAnAdmission() throws Exception {
        SlackSendFence.ADMISSION.set(new SlackSendFence.Admission(SlackSendFence.Write.DELETE, () -> true));

        assertThat(slack.methods(TOKEN).chatDelete(DELETE).isOk()).isTrue();
        assertThatThrownBy(() -> slack.methods(TOKEN).chatDelete(DELETE)).isInstanceOf(ProtocolException.class);
        assertThat(slackApi.getRequestCount()).isOne();
    }

    @ParameterizedTest
    @CsvSource({
        "chat.postEphemeral, 1",
        "conversations.join, 1",
        "views.publish, 1",
        "conversations.history, 2",
        "users.info, 2"
    })
    void shouldRepeatOnlyAReadWhenTheConnectionBreaksAfterTheRequest(String method, int requests) throws Exception {
        // OkHttp repeats a request only on a connection that already carried one.
        slack.methods(TOKEN).authTest(request -> request);
        slackApi.enqueue(new MockResponse.Builder()
                .onResponseStart(new SocketEffect.CloseSocket())
                .build());
        slackApi.enqueue(OK);

        var failure = catchThrowable(() -> slack.methods(TOKEN)
                .runPostFormWithToken(new FormBody.Builder(), method, TOKEN)
                .close());

        assertThat(failure != null).isEqualTo(requests == 1);
        assertThat(slackApi.takeRequest().getUrl().encodedPath()).isEqualTo("/api/auth.test");
        assertThat(slackApi.getRequestCount() - 1).isEqualTo(requests);
        assertThat(slackApi.takeRequest().getUrl().encodedPath()).isEqualTo("/api/" + method);
    }

    @Test
    void shouldSendOtherSlackMethodsWithoutPostAdmission() throws Exception {
        assertThat(slack.methods(TOKEN).authTest(request -> request).isOk()).isTrue();
        assertThat(slackApi.getRequestCount()).isOne();
    }
}
