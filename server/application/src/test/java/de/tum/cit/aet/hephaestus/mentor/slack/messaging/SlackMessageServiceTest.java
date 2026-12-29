package de.tum.cit.aet.hephaestus.mentor.slack.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.slack.api.SlackConfig;
import com.slack.api.model.ResponseMetadata;
import com.slack.api.model.view.View;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.MessageGrant;
import de.tum.cit.aet.hephaestus.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.provider.slack.client.LocalSlack;
import de.tum.cit.aet.hephaestus.connections.provider.slack.client.SlackProperties;
import de.tum.cit.aet.hephaestus.connections.provider.slack.credential.SlackGrants;
import de.tum.cit.aet.hephaestus.connections.provider.slack.credential.SlackTokenAnswer;
import de.tum.cit.aet.hephaestus.connections.provider.slack.credential.SlackTokenAnswers;
import de.tum.cit.aet.hephaestus.delivery.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.delivery.action.DeliveryMarkers.SlackConversation;
import de.tum.cit.aet.hephaestus.delivery.egress.EgressGuards;
import de.tum.cit.aet.hephaestus.mentor.slack.messaging.SlackMessageService.ChannelAccess;
import de.tum.cit.aet.hephaestus.mentor.slack.messaging.SlackMessageService.EphemeralMessage;
import de.tum.cit.aet.hephaestus.mentor.slack.messaging.SlackMessageService.HomeView;
import de.tum.cit.aet.hephaestus.mentor.slack.messaging.SlackMessageService.Reader;
import de.tum.cit.aet.hephaestus.mentor.spi.Route;
import de.tum.cit.aet.hephaestus.mentor.spi.Transport;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.stream.Stream;
import mockwebserver3.Dispatcher;
import mockwebserver3.MockResponse;
import mockwebserver3.MockWebServer;
import mockwebserver3.RecordedRequest;
import okio.ByteString;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;

class SlackMessageServiceTest extends BaseUnitTest {
    private static final MessageGrant GRANT = new MessageGrant(7L, 42L, "T1", 1L, ConnectionPurpose.WORK, "UBOT");
    private static final MessageGrant RESTORE_GRANT =
            new MessageGrant(7L, 42L, "T1", 1L, ConnectionPurpose.RESTORE_READBACK, "UBOT");

    @Mock
    private SlackGrants grants;

    @Mock
    private SlackTokenAnswers tokenAnswers;

    private LocalSlackMessages service;

    /** Read by the guard on the test's thread, and set by a local Slack server's thread in one test. */
    private volatile boolean silentModeEngaged;

    /** The time of the local gateways' throttle budgets, so no throttle wait takes real time. */
    private VirtualSlackTime time;

    @BeforeEach
    void setUp() {
        silentModeEngaged = false;
        time = new VirtualSlackTime();
        service = localMessages(LocalSlack.configOf(SlackProperties.SLACK));
    }

    @AfterEach
    void closeService() throws Exception {
        service.close();
    }

    /** One guard fronts every content send; parameterizing pins each entry point without triplicating. */
    @ParameterizedTest(name = "{0} is refused while silent mode is engaged")
    @MethodSource("outboundSends")
    void silentModeRefusesEveryOutboundSend(String name, ThrowingSend send) {
        silentModeEngaged = true;

        assertThatThrownBy(() -> send.run(service))
                .isInstanceOf(SlackSendException.class)
                .satisfies(
                        ex -> assertThat(((SlackSendException) ex).slackError()).isEqualTo("silent_mode_engaged"));
        verifyNoInteractions(grants);
    }

    @FunctionalInterface
    interface ThrowingSend {
        void run(SlackMessageService service);
    }

    private static Stream<Arguments> outboundSends() {
        return Stream.of(
                Arguments.of("sendEphemeralForWorkspace", (ThrowingSend)
                        s -> s.sendEphemeralForWorkspace(7L, "C1ABCDEFGH", "U123", List.of(), "f")),
                Arguments.of("postAdmitted", (ThrowingSend) s -> s.postAdmitted(
                        7L, new SlackMessageService.Outgoing("D1ABCDEFGH", null, List.of(), "hi", null), () -> true)),
                Arguments.of("joinPublicChannel", (ThrowingSend) s -> s.joinPublicChannel(7L, "C1ABCDEFGH")));
    }

    /** App Home is a direct interaction reply; Silent Mode skips it without failing the inbound event. */
    @Test
    void shouldSkipTheDirectHomeReplyWhileSilentModeIsEngaged() {
        silentModeEngaged = true;
        assertThatCode(() -> service.publishHomeView(
                        7L,
                        "T123",
                        "U123",
                        new HomeView(View.builder().build(), null),
                        ConnectionPurpose.WORK,
                        () -> true))
                .doesNotThrowAnyException();
        verifyNoInteractions(grants);
    }

    @Test
    void shouldSendNeitherReplyWhenAReinstalledTeamDoesNotHaveTheRecordedDecision() throws Exception {
        try (MockWebServer slackApi = new MockWebServer()) {
            slackApi.start();
            var local = new LocalSlackMessages(
                    grants,
                    LocalSlack.calls(localConfig(slackApi, 1000), grants, tokenAnswers, time.clock()),
                    EgressGuards.open(),
                    time);
            try {
                BooleanSupplier eligible = () -> false;
                when(grants.find(7L, "TOLD", ConnectionPurpose.CONSENT_WITHDRAWAL, eligible))
                        .thenReturn(Optional.empty());

                assertThatThrownBy(() -> local.sendEphemeralForTeam(
                                7L,
                                "TOLD",
                                new Reader("C123", "U123"),
                                new EphemeralMessage(List.of(), "saved"),
                                ConnectionPurpose.CONSENT_WITHDRAWAL,
                                eligible))
                        .isInstanceOf(SlackSendException.class);
                assertThatThrownBy(() -> local.publishHomeView(
                                7L,
                                "TOLD",
                                "U123",
                                new HomeView(View.builder().build(), "original-view"),
                                ConnectionPurpose.CONSENT_WITHDRAWAL,
                                eligible))
                        .isInstanceOf(SlackSendException.class);
                assertThat(slackApi.getRequestCount()).isZero();
            } finally {
                local.close();
            }
        }
    }

    @Test
    void shouldKeepTheNewerHomeViewWhenSlackRejectsTheDeferredWithdrawalView() throws Exception {
        try (MockWebServer slackApi = new MockWebServer()) {
            var acceptedViews = new CopyOnWriteArrayList<String>();
            slackApi.setDispatcher(new Dispatcher() {
                @Override
                public MockResponse dispatch(RecordedRequest request) {
                    String body = bodyOf(request);
                    if (body.contains("hash=original-view") && !acceptedViews.isEmpty()) {
                        return json("{\"ok\":false,\"error\":\"hash_conflict\"}");
                    }
                    acceptedViews.add(body);
                    return json("{\"ok\":true}");
                }
            });
            slackApi.start();
            SlackConfig config = localConfig(slackApi, 1000);
            BooleanSupplier eligible = () -> true;
            when(grants.find(7L, "T123", ConnectionPurpose.WORK, eligible)).thenReturn(Optional.of(GRANT));
            tokenIs("xoxb-test");
            var local = new LocalSlackMessages(
                    grants, LocalSlack.calls(config, grants, tokenAnswers, time.clock()), EgressGuards.open(), time);
            try {
                var allowed =
                        View.builder().type("home").callbackId("allowed-view").build();
                var withdrawn =
                        View.builder().type("home").callbackId("withdrawn-view").build();
                local.publishHomeView(
                        7L, "T123", "U123", new HomeView(allowed, null), ConnectionPurpose.WORK, eligible);
                assertThatThrownBy(() -> local.publishHomeView(
                                7L,
                                "T123",
                                "U123",
                                new HomeView(withdrawn, "original-view"),
                                ConnectionPurpose.WORK,
                                eligible))
                        .isInstanceOfSatisfying(
                                SlackSendException.class,
                                refused -> assertThat(refused.slackError()).isEqualTo("hash_conflict"));
                assertThat(acceptedViews)
                        .singleElement()
                        .asString()
                        .contains("allowed-view")
                        .doesNotContain("hash=");
                assertThat(slackApi.getRequestCount()).isEqualTo(2);
            } finally {
                local.close();
            }
        }
    }

    @Test
    void postMessage_noToken_throwsSlackSendException() {
        when(grants.find(anyLong())).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.postAdmitted(
                        7L,
                        new SlackMessageService.Outgoing("C1ABCDEFGH", null, List.of(), "fallback", null),
                        () -> true))
                .isInstanceOf(SlackSendException.class)
                .satisfies(ex -> {
                    SlackSendException sse = (SlackSendException) ex;
                    assertThat(sse.workspaceId()).isEqualTo(7L);
                    assertThat(sse.channelId()).isEqualTo("C1ABCDEFGH");
                    assertThat(sse.slackError()).isEqualTo("no_active_slack_connection");
                });
    }

    @Test
    void shouldRejectAPostWhenSilentModeEngagesDuringCredentialResolution() {
        when(grants.find(anyLong())).thenAnswer(_ -> {
            silentModeEngaged = true;
            return Optional.of(GRANT);
        });

        assertThatThrownBy(() -> service.postAdmitted(
                        7L,
                        new SlackMessageService.Outgoing("C1ABCDEFGH", null, List.of(), "message", null),
                        () -> true))
                .isInstanceOf(SlackSendException.class)
                .satisfies(
                        ex -> assertThat(((SlackSendException) ex).slackError()).isEqualTo("silent_mode_engaged"));
    }

    @Test
    void shouldFailAWriteOnceAsATransportFailureWhenSlackAnswersAfterTheCallDeadline() throws Exception {
        CountDownLatch released = new CountDownLatch(1);
        try (MockWebServer slackApi = new MockWebServer()) {
            // Slack answers the write only after the test ends, so only the call deadline can end the call: no answer
            // races the deadline, however slowly the test runs.
            slackApi.setDispatcher(new Dispatcher() {
                @Override
                public MockResponse dispatch(RecordedRequest request) throws InterruptedException {
                    released.await();
                    return json("{\"ok\":true,\"channel\":\"D1ABCDEFGH\",\"ts\":\"171234.5678\"}");
                }
            });
            slackApi.start();
            SlackConfig config = localConfig(slackApi, 300);
            LocalSlackMessages local = localService(config);
            try {
                assertThatThrownBy(() -> local.postAdmitted(
                                7L,
                                new SlackMessageService.Outgoing("D1ABCDEFGH", null, List.of(), "hi", null),
                                () -> true))
                        .isInstanceOfSatisfying(
                                SlackSendException.class,
                                e -> assertThat(e.slackError()).isEqualTo("transport_failure"));
            } finally {
                released.countDown();
                local.close();
            }

            // The deadline may end the call before the request reaches the server, so the server holds at most the one
            // write: a failed transport is not tried again.
            assertThat(slackApi.getRequestCount()).isLessThanOrEqualTo(1);
        }
    }

    @Test
    void shouldPostWithoutReadingSilentModeAgainAfterAdmission() throws Exception {
        try (MockWebServer slackApi = new MockWebServer()) {
            slackApi.start();
            slackApi.enqueue(json("{\"ok\":true,\"channel\":\"D1ABCDEFGH\",\"ts\":\"171234.5678\"}"));
            SlackConfig config = localConfig(slackApi);
            try (LocalSlackMessages local = localService(config)) {
                assertThat(local.postAdmitted(
                                7L, new SlackMessageService.Outgoing("D1ABCDEFGH", null, List.of(), "hi", null), () -> {
                                    silentModeEngaged = true;
                                    return true;
                                }))
                        .isEqualTo(new SlackMessageService.Posted("D1ABCDEFGH", "171234.5678"));
            }
            assertThat(slackApi.getRequestCount()).isOne();
        }
    }

    @Test
    void shouldDeferAPostBeforeAdmissionUntilTheLimitOfAnEarlierPostEnds() throws Exception {
        try (MockWebServer slackApi = new MockWebServer()) {
            slackApi.start();
            slackApi.enqueue(limitedFor(121));
            slackApi.enqueue(json("{\"ok\":true,\"channel\":\"D1ABCDEFGH\",\"ts\":\"171234.5678\"}"));
            var admissions = new AtomicInteger();

            try (LocalSlackMessages local = localService(slackApi)) {
                assertLimited(() -> post(local, 7L, admissions), 121);
                time.advance(250);
                assertLimited(() -> post(local, 7L, admissions), 121);
            }
            assertThat(admissions).hasValue(1);
            assertThat(slackApi.getRequestCount()).isOne();
            assertThat(time.waits()).isEmpty();
        }
    }

    @Test
    void shouldAdmitAPostWhenSlackLimitsOnlyAnotherTeam() throws Exception {
        try (MockWebServer slackApi = new MockWebServer()) {
            slackApi.start();
            slackApi.enqueue(limitedFor(121));
            slackApi.enqueue(json("{\"ok\":true,\"channel\":\"D1ABCDEFGH\",\"ts\":\"171234.5678\"}"));
            var admissions = new AtomicInteger();

            try (LocalSlackMessages local = localService(slackApi)) {
                var other = new MessageGrant(8L, 43L, "T2", 1L, ConnectionPurpose.WORK, null);
                when(grants.find(8L)).thenReturn(Optional.of(other));
                when(grants.token(other)).thenReturn(new BearerToken("xoxb-other", null));
                assertLimited(() -> post(local, 8L, admissions), 121);

                assertThat(post(local, 7L, admissions))
                        .isEqualTo(new SlackMessageService.Posted("D1ABCDEFGH", "171234.5678"));
            }
            assertThat(admissions).hasValue(2);
            assertThat(slackApi.getRequestCount()).isEqualTo(2);
        }
    }

    private static SlackMessageService.Posted post(
            SlackMessageService messages, long workspaceId, AtomicInteger admissions) {
        return messages.postAdmitted(
                workspaceId,
                new SlackMessageService.Outgoing("D1ABCDEFGH", null, List.of(), "hi", null),
                () -> admissions.incrementAndGet() > 0);
    }

    private static void assertLimited(ThrowingCallable call, long seconds) {
        assertThatThrownBy(call).isInstanceOfSatisfying(SlackSendException.class, failure -> {
            assertThat(failure.isRefusedForNow()).isTrue();
            assertThat(failure.retryAfterMillis()).isEqualTo(TimeUnit.SECONDS.toMillis(seconds));
        });
    }

    private static MockResponse limitedFor(long seconds) {
        return new MockResponse.Builder()
                .code(429)
                .addHeader("Retry-After", String.valueOf(seconds))
                .addHeader("Content-Type", "application/json")
                .body("{\"ok\":false,\"error\":\"ratelimited\"}")
                .build();
    }

    /** Slack limits each Web API method on its own; a throttled history read does not throttle chat.postMessage. */
    @Test
    void shouldPostWhenOnlyAHistoryReadOfTheWorkspaceWasThrottled() throws Exception {
        try (MockWebServer slackApi = new MockWebServer()) {
            var historyCalls = new AtomicInteger();
            slackApi.setDispatcher(new Dispatcher() {
                @Override
                public MockResponse dispatch(RecordedRequest request) {
                    String path = request.getUrl().encodedPath();
                    if (path.equals("/api/conversations.history"))
                        return historyCalls.getAndIncrement() == 0
                                ? new MockResponse.Builder()
                                        .code(429)
                                        .addHeader("Retry-After", "30")
                                        .addHeader("Content-Type", "application/json")
                                        .body("{\"ok\":false,\"error\":\"ratelimited\"}")
                                        .build()
                                : json("{\"ok\":true,\"messages\":[],\"has_more\":false}");
                    return json("{\"ok\":true,\"channel\":\"D1ABCDEFGH\",\"ts\":\"171234.5678\"}");
                }
            });
            slackApi.start();
            SlackConfig config = localConfig(slackApi);

            try (LocalSlackMessages local = localService(config)) {
                local.fetchHistoryPage(GRANT, "C1ABCDEFGH", "100.000001", "200.000001", null, 15);
                assertThat(historyCalls).hasValue(2);

                assertThat(local.postAdmitted(
                                7L,
                                new SlackMessageService.Outgoing("D1ABCDEFGH", null, List.of(), "hi", null),
                                () -> true))
                        .isEqualTo(new SlackMessageService.Posted("D1ABCDEFGH", "171234.5678"));
            }
        }
    }

    @Test
    void shouldReturnTheFirstPostThrottleToTheOutbox() throws Exception {
        try (MockWebServer slackApi = new MockWebServer()) {
            slackApi.start();
            slackApi.enqueue(throttled());
            SlackConfig config = localConfig(slackApi);
            try (LocalSlackMessages local = localService(config)) {
                assertThatThrownBy(() -> local.postAdmitted(
                                7L,
                                new SlackMessageService.Outgoing("D1ABCDEFGH", null, List.of(), "hi", null),
                                () -> true))
                        .isInstanceOfSatisfying(
                                SlackSendException.class,
                                e -> assertThat(e.isRefusedForNow()).isTrue());
            }

            assertThat(time.waits()).isEmpty();
            assertThat(slackApi.takeRequest().getUrl().encodedPath()).isEqualTo("/api/chat.postMessage");
            assertThat(slackApi.getRequestCount()).isOne();
        }
    }

    @Test
    void shouldNotTryAThrottledWriteAgainWhenSilentModeEngagesDuringTheWait() throws Exception {
        List<String> paths = new CopyOnWriteArrayList<>();
        try (MockWebServer slackApi = new MockWebServer()) {
            slackApi.setDispatcher(new Dispatcher() {
                @Override
                public MockResponse dispatch(RecordedRequest request) {
                    paths.add(request.getUrl().encodedPath());
                    // An operator engages Silent Mode while Slack throttles the write.
                    silentModeEngaged = true;
                    return throttled();
                }
            });
            slackApi.start();
            LocalSlackMessages local = localService(slackApi);
            try {
                assertThatThrownBy(() -> local.sendEphemeralForWorkspace(7L, "D1ABCDEFGH", "U1", List.of(), "hi"))
                        .isInstanceOfSatisfying(
                                SlackSendException.class,
                                e -> assertThat(e.slackError()).isEqualTo("silent_mode_engaged"));
            } finally {
                local.close();
            }

            assertThat(paths).containsExactly("/api/chat.postEphemeral");
        }
    }

    private static MockResponse throttled() {
        return new MockResponse.Builder()
                .code(429)
                .addHeader("Retry-After", "0")
                .addHeader("Content-Type", "application/json")
                .body("{\"ok\":false,\"error\":\"ratelimited\"}")
                .build();
    }

    @Test
    void shouldRefuseAHistoryPageThatHasMoreButNoCursor() throws Exception {
        try (MockWebServer slackApi = new MockWebServer()) {
            slackApi.start();
            slackApi.enqueue(json("{\"ok\":true,\"messages\":[],\"has_more\":true}"));
            LocalSlackMessages local = localService(slackApi);
            try {
                assertThatThrownBy(() -> local.fetchHistoryPage(GRANT, "C1", "100.000001", "200.000001", null, 15))
                        .isInstanceOfSatisfying(
                                SlackSendException.class,
                                refused -> assertThat(refused.slackError()).isEqualTo("history_truncated"));
            } finally {
                local.close();
            }

            assertThat(bodyOf(slackApi.takeRequest()))
                    .as("both ends of the range are read, so a stored message on an end is never missed")
                    .contains("inclusive=1");
        }
    }

    private static final String FULL_MEMBER = """
            {"ok":true,"user":{"id":"U1","team_id":"T1","is_restricted":false,"is_ultra_restricted":false,
            "is_bot":false,"is_app_user":false,"deleted":false}}
            """;
    private static final String CHANNEL = """
            {"ok":true,"channel":{"id":"C1","context_team_id":"T1","is_member":true,"is_archived":false,
            "is_channel":true,"is_group":false,"is_im":false,"is_mpim":false,"is_private":false}}
            """;

    private static Stream<Arguments> channelFlags() {
        var privateChannel = CHANNEL.replace("is_private\":false", "is_private\":true");
        var group = privateChannel
                .replace("is_channel\":true", "is_channel\":false")
                .replace("is_group\":false", "is_group\":true");
        return Stream.of(
                Arguments.of(CHANNEL, ChannelAccess.PUBLIC),
                Arguments.of(privateChannel, ChannelAccess.PRIVATE),
                Arguments.of(group, ChannelAccess.PRIVATE),
                Arguments.of(group.replace("is_private\":true", "is_private\":false"), ChannelAccess.UNAVAILABLE),
                Arguments.of(CHANNEL.replace("context_team_id", "missing"), ChannelAccess.UNAVAILABLE),
                Arguments.of(CHANNEL.replace("is_private", "missing"), ChannelAccess.UNAVAILABLE),
                Arguments.of(CHANNEL.replace("T1", "T2"), ChannelAccess.UNAVAILABLE),
                Arguments.of(CHANNEL.replace("C1", "C2"), ChannelAccess.UNAVAILABLE),
                Arguments.of(CHANNEL.replace("is_archived", "unknown"), ChannelAccess.UNAVAILABLE),
                Arguments.of(CHANNEL.replace("is_member", "unknown"), ChannelAccess.UNAVAILABLE));
    }

    @ParameterizedTest
    @MethodSource("channelFlags")
    void shouldCheckTheConnectedTeamsChannelFlagsBeforeShowingMessages(String channel, ChannelAccess expected)
            throws Exception {
        try (MockWebServer api = new MockWebServer()) {
            api.start();
            api.enqueue(json(FULL_MEMBER));
            api.enqueue(json(channel));
            try (var local = localService(api)) {
                assertThat(local.channelAccess(GRANT, "C1", "U1")).isEqualTo(expected);
            }
        }
    }

    @Test
    void shouldRefuseGuestsDepartedUsersUnknownFlagsAndUnavailableSlackBeforeLookingUpTheChannel() throws Exception {
        try (MockWebServer api = new MockWebServer()) {
            api.start();
            try (var local = localService(api)) {
                for (String member : List.of(
                        FULL_MEMBER.replace("is_restricted\":false", "is_restricted\":true"),
                        FULL_MEMBER.replace("deleted\":false", "deleted\":true"),
                        FULL_MEMBER.replace("is_ultra_restricted", "unknown"),
                        FULL_MEMBER.replace("T1", "T2"),
                        "{}",
                        "{invalid")) {
                    api.enqueue(json(member));
                    assertThat(local.channelAccess(GRANT, "C1", "U1")).isEqualTo(ChannelAccess.UNAVAILABLE);
                }
                assertThat(api.getRequestCount()).isEqualTo(6);
            }
        }
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{\"ok\":\"true\",\"members\":[\"U1\"]}",
                "{\"ok\":true,\"members\":[\"U1\",123]}",
                "{\"ok\":false,\"ok\":true,\"members\":[\"U1\"]}",
                "{\"ok\":true,\"members\":[\"U1\"]}{}",
                "{invalid"
            })
    void shouldRejectMalformedPrivateChannelMembership(String payload) throws Exception {
        try (MockWebServer api = new MockWebServer()) {
            api.start();
            api.enqueue(json(payload));
            try (var local = localService(api)) {
                assertThatThrownBy(() -> local.memberPageOnce(GRANT, "C1", null, 200))
                        .isInstanceOf(SlackSendException.class);
            }
        }
    }

    @Test
    void shouldReadAPageOfChannelMembersWithItsCursor() throws Exception {
        try (MockWebServer slackApi = new MockWebServer()) {
            slackApi.start();
            slackApi.enqueue(
                    json("{\"ok\":true,\"members\":[\"U1\",\"U2\"],\"response_metadata\":{\"next_cursor\":\"c2\"}}"));
            slackApi.enqueue(json("{\"ok\":false,\"error\":\"channel_not_found\"}"));
            LocalSlackMessages local = localService(slackApi);
            try {
                var page = local.fetchMemberPage(GRANT, "C1", null, 1000);

                assertThat(page.members()).containsExactly("U1", "U2");
                assertThat(page.nextCursor()).isEqualTo("c2");
                assertThatThrownBy(() -> local.fetchMemberPage(GRANT, "C1", "c2", 1000))
                        .isInstanceOfSatisfying(
                                SlackSendException.class,
                                refused -> assertThat(refused.slackError()).isEqualTo("channel_not_found"));
            } finally {
                local.close();
            }
        }
    }

    /** Messages whose calls go to {@code slackApi} under the workspace's connection. The test closes them. */
    private LocalSlackMessages localService(MockWebServer slackApi) {
        return localService(localConfig(slackApi));
    }

    private static SlackConfig localConfig(MockWebServer slackApi) {
        return LocalSlack.configOf(slackApi.url("/").toString());
    }

    private static SlackConfig localConfig(MockWebServer slackApi, int callTimeoutMs) {
        SlackConfig config = localConfig(slackApi);
        config.setHttpClientCallTimeoutMillis(callTimeoutMs);
        return config;
    }

    private LocalSlackMessages localService(SlackConfig config) {
        lenient().when(grants.find(anyLong())).thenReturn(Optional.of(GRANT));
        lenient().when(grants.find(anyLong(), any())).thenReturn(Optional.of(GRANT));
        lenient().when(grants.token(GRANT)).thenReturn(new BearerToken("xoxb-test", null));
        return localMessages(config);
    }

    private LocalSlackMessages localMessages(SlackConfig config) {
        return new LocalSlackMessages(
                grants,
                LocalSlack.calls(config, grants, tokenAnswers, time.clock()),
                EgressGuards.of(() -> silentModeEngaged, () -> false),
                time);
    }

    private void tokenIs(String token) {
        when(grants.token(GRANT)).thenReturn(new BearerToken(token, null));
    }

    private void restoreFindsTheBot() {
        when(grants.findWithBot(7L, "T1", ConnectionPurpose.RESTORE_READBACK)).thenReturn(Optional.of(RESTORE_GRANT));
        when(grants.token(RESTORE_GRANT)).thenReturn(new BearerToken("test-token", null));
    }

    private static MockResponse json(String body) {
        return new MockResponse.Builder()
                .code(200)
                .addHeader("Content-Type", "application/json")
                .body(body)
                .build();
    }

    private static String bodyOf(RecordedRequest request) {
        ByteString body = request.getBody();
        assertThat(body).isNotNull();
        return body == null ? "" : body.utf8();
    }

    @Test
    void shouldReportATokenThatSlackRefusesExceptWhileARestoreReads() throws Exception {
        try (MockWebServer api = new MockWebServer()) {
            api.setDispatcher(new Dispatcher() {
                @Override
                public MockResponse dispatch(RecordedRequest request) {
                    return json("{\"ok\":false,\"error\":\"token_revoked\"}");
                }
            });
            api.start();
            String token = "xoxb-test";
            when(grants.find(7L)).thenReturn(Optional.of(GRANT));
            tokenIs(token);
            restoreFindsTheBot();
            try (var local = localMessages(localConfig(api))) {
                assertThatThrownBy(() ->
                                local.readOwnMessages(historyOf("T1"), ConnectionPurpose.RESTORE_READBACK, m -> true))
                        .isInstanceOf(SlackSendException.class);
                assertThat(api.getRequestCount()).isPositive();
                verifyNoInteractions(tokenAnswers);

                List<Runnable> calls = List.of(
                        () -> local.lookupConversation(7L, "C1"),
                        () -> assertThatThrownBy(() -> local.isCurrentFullMember(7L, "T1", "U1"))
                                .isInstanceOf(RuntimeException.class),
                        () -> assertThatThrownBy(() -> local.postAdmitted(
                                        7L,
                                        new SlackMessageService.Outgoing("D1", null, List.of(), "hi", null),
                                        () -> true))
                                .isInstanceOf(SlackSendException.class));
                for (Runnable call : calls) {
                    call.run();
                    verify(tokenAnswers).answered(7L, token, SlackTokenAnswer.ENDED);
                    clearInvocations(tokenAnswers);
                }
            }
        }
    }

    @Test
    void shouldTellThatAHistoryPageHasMoreWhenSlackSetsHasMoreOrANextCursor() {
        ResponseMetadata next = new ResponseMetadata();
        next.setNextCursor("bmV4dF90czoxNzEyMzQ1Njc4");
        ResponseMetadata last = new ResponseMetadata();
        last.setNextCursor("");

        assertThat(SlackMessageService.Matches.holdsMore(true, null)).isTrue();
        assertThat(SlackMessageService.Matches.holdsMore(false, next)).isTrue();
        assertThat(SlackMessageService.Matches.holdsMore(false, last)).isFalse();
        assertThat(SlackMessageService.Matches.holdsMore(false, null)).isFalse();
    }

    @Test
    void shouldRecoverTheAcceptedBoundPostWhenItsReceiptOmitsTheChannel() throws Exception {
        try (MockWebServer api = new MockWebServer()) {
            var posts = new AtomicInteger();
            api.setDispatcher(new Dispatcher() {
                @Override
                public MockResponse dispatch(RecordedRequest request) {
                    return switch (request.getUrl().encodedPath()) {
                        case "/api/chat.postMessage" -> {
                            posts.incrementAndGet();
                            assertThat(URLDecoder.decode(bodyOf(request), StandardCharsets.UTF_8))
                                    .contains(
                                            "channel=D1",
                                            "thread_ts=90.000001",
                                            "\"event_type\":\"hephaestus_delivery\"",
                                            "\"v\":1",
                                            "\"kind\":\"answer\"",
                                            "\"key\":\"opaque\"",
                                            "\"covers\":[\"100.000001\"]")
                                    .doesNotContain("mentor_effect");
                            yield json("{\"ok\":true,\"ts\":\"110.000001\"}");
                        }
                        case "/api/conversations.replies" -> {
                            assertThat(bodyOf(request)).contains("channel=D1", "ts=90.000001", "oldest=100.000001");
                            yield json("""
                                    {"ok":true,"messages":[{"ts":"110.000001","user":"UBOT","thread_ts":"90.000001",
                                    "metadata":{"event_type":"hephaestus_delivery","event_payload":
                                    {"v":1,"kind":"answer","key":"opaque","covers":["100.000001"]}}}]}
                                    """);
                        }
                        default -> new MockResponse.Builder().code(400).build();
                    };
                }
            });
            api.start();
            try (var local = localMessages(localConfig(api))) {
                var route = bind(local, "90.000001");
                assertThatThrownBy(() -> route.post(
                                List.of(),
                                "fixed notice",
                                new DeliveryKeys.SlackPayload(
                                        DeliveryKeys.SlackKind.ANSWER, "opaque", List.of("100.000001"), null),
                                () -> true))
                        .isInstanceOfSatisfying(
                                SlackSendException.class,
                                error -> assertThat(error.slackError()).isEqualTo("invalid_receipt"));
                assertThat(route.readPost("opaque", 1).ts()).containsExactly("110.000001");
                assertThat(posts).hasValue(1);
                verify(grants).findWithBot(7L, 42L, "T1", ConnectionPurpose.WORK);
                verify(grants, never()).find(anyLong());
            }
        }
    }

    @Test
    void shouldPreserveRetryAfterWhenBoundReadbackIsThrottledPastItsBudget() throws Exception {
        try (MockWebServer api = new MockWebServer()) {
            api.enqueue(new MockResponse.Builder()
                    .code(429)
                    .addHeader("Retry-After", "121")
                    .addHeader("Content-Type", "application/json")
                    .body("{\"ok\":false,\"error\":\"ratelimited\"}")
                    .build());
            api.start();
            var config = localConfig(api);
            try (var local = localMessages(config)) {
                assertThatThrownBy(() -> bind(local, null).readPost("opaque", 1))
                        .isInstanceOfSatisfying(
                                SlackSendException.class,
                                error -> assertThat(error.retryAfterMillis()).isEqualTo(121_000L));
            }
        }
    }

    @Test
    void shouldNotTreatAMatchingMarkerWithoutATimestampAsAbsent() throws Exception {
        try (MockWebServer api = new MockWebServer()) {
            api.setDispatcher(new Dispatcher() {
                @Override
                public MockResponse dispatch(RecordedRequest request) {
                    return json("""
                            {"ok":true,"has_more":false,"messages":[{"user":"UBOT",
                            "metadata":{"event_type":"hephaestus_delivery","event_payload":{"v":1,"kind":"receipt","key":"opaque"}}}]}
                            """);
                }
            });
            api.start();
            try (var local = localMessages(localConfig(api))) {
                assertThat(bind(local, null).readPost("opaque", 1))
                        .isEqualTo(new SlackMessageService.Matches(List.of(), true));
            }
        }
    }

    @Test
    void shouldFindOnlyTheDeliveryOfTheKeyAndLeaveAKeylessOneUnconfirmed() throws Exception {
        try (MockWebServer api = new MockWebServer()) {
            api.setDispatcher(new Dispatcher() {
                @Override
                public MockResponse dispatch(RecordedRequest request) {
                    return json("""
                            {"ok":true,"has_more":false,"messages":[
                            {"ts":"110.000001","user":"UBOT",
                            "metadata":{"event_type":"hephaestus_delivery","event_payload":{"v":1,"kind":"receipt","key":"other"}}},
                            {"ts":"111.000001","user":"UBOT",
                            "metadata":{"event_type":"mentor_effect","event_payload":{"marker":"opaque"}}},
                            {"ts":"112.000001","user":"UBOT",
                            "metadata":{"event_type":"hephaestus_delivery","event_payload":{"v":1,"kind":"receipt","key":"opaque"}}}]}
                            """);
                }
            });
            api.start();
            try (var local = localMessages(localConfig(api))) {
                assertThat(bind(local, null).readPost("opaque", 1))
                        .isEqualTo(new SlackMessageService.Matches(List.of("112.000001"), false));
            }
        }
        try (MockWebServer api = new MockWebServer()) {
            api.setDispatcher(new Dispatcher() {
                @Override
                public MockResponse dispatch(RecordedRequest request) {
                    return json("""
                            {"ok":true,"has_more":false,"messages":[{"ts":"110.000001","user":"UBOT",
                            "metadata":{"event_type":"hephaestus_delivery","event_payload":{"v":1,"kind":"receipt"}}}]}
                            """);
                }
            });
            api.start();
            try (var local = localMessages(localConfig(api))) {
                assertThat(bind(local, null).readPost("opaque", 1))
                        .isEqualTo(new SlackMessageService.Matches(List.of(), true));
            }
        }
    }

    @Test
    void shouldLeaveABotPostWithNoAuthorOrMetadataUnconfirmed() throws Exception {
        try (MockWebServer api = new MockWebServer()) {
            api.enqueue(json("""
                    {"ok":true,"has_more":false,"messages":[{"bot_id":"B1","ts":"110.000001"}]}
                    """));
            api.start();
            var config = localConfig(api);
            try (var local = localMessages(config)) {
                assertThat(bind(local, null).readPost("opaque", 1))
                        .isEqualTo(new SlackMessageService.Matches(List.of(), true));
            }
        }
    }

    /** Review probe premise (passes): an unreachable Slack fails the post without asking for admission. */
    @Test
    void probeAPostThatCannotConnectNeverAsksForAdmission() throws Exception {
        MockWebServer api = new MockWebServer();
        api.start();
        var config = localConfig(api, 1000);
        api.close();
        var asked = new AtomicInteger();
        try (var local = localMessages(config)) {
            var route = bind(local, null);
            assertThatThrownBy(() -> route.post(
                            List.of(),
                            "fixed notice",
                            new DeliveryKeys.SlackPayload(DeliveryKeys.SlackKind.RECEIPT, "opaque", List.of(), null),
                            () -> {
                                asked.incrementAndGet();
                                return true;
                            }))
                    .isInstanceOfSatisfying(
                            SlackSendException.class,
                            error -> assertThat(error.slackError()).isEqualTo("transport_failure"));
            assertThat(asked).hasValue(0);
        }
    }

    private SlackMessageService.BoundRoute bind(SlackMessageService service, @Nullable String parent) {
        when(grants.findWithBot(7L, 42L, "T1", ConnectionPurpose.WORK)).thenReturn(Optional.of(GRANT));
        tokenIs("xoxb-test");
        return service.bind(
                        new Route(Transport.SLACK, "T1", "D1", parent, "100.000001", 7L, 42L, 9L, "U1"),
                        ConnectionPurpose.WORK)
                .orElseThrow();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldSendTheFullRestoreWindowAndCursorToSlack(boolean threaded) throws Exception {
        try (MockWebServer api = new MockWebServer()) {
            when(grants.token(RESTORE_GRANT)).thenReturn(new BearerToken("test-token", null));
            api.start();
            api.enqueue(json("""
                {"ok":true,"messages":[],"has_more":true,"response_metadata":{"next_cursor":"more"}}
                """));
            SlackConfig config = localConfig(api);
            try (var local = localMessages(config)) {
                var target = new SlackConversation("T1", "D1", threaded ? "90.000001" : null, "100.0", "200.0");
                var page = local.deliveryPage(7L, target, RESTORE_GRANT, "prior");
                assertThat(page.nextCursor()).isEqualTo("more");
            }
            var request = api.takeRequest();
            assertThat(request.getUrl().encodedPath())
                    .isEqualTo(threaded ? "/api/conversations.replies" : "/api/conversations.history");
            String body = bodyOf(request);
            assertThat(body)
                    .contains(
                            "channel=D1",
                            "oldest=100.0",
                            "latest=200.0",
                            "cursor=prior",
                            "inclusive=1",
                            "include_all_metadata=1");
            if (threaded) assertThat(body).contains("ts=90.000001");
        }
    }

    @Test
    void shouldFindTheRestoreMarkerWhenTheRecordedTeamBotWroteIt() throws Exception {
        try (MockWebServer api = new MockWebServer()) {
            api.start();
            api.enqueue(json("""
                {"ok":true,"messages":[
                  {"user":"UOTHER","ts":"110.000001","text":"marker"},
                  {"user":"UBOT","ts":"111.000002","text":"marker"}
                ]}
                """));
            restoreFindsTheBot();
            var config = localConfig(api);

            try (var local = localMessages(config)) {
                assertThat(local.readOwnMessages(
                                historyOf("T1"), ConnectionPurpose.RESTORE_READBACK, m -> "marker".equals(m.getText())))
                        .isEqualTo(new SlackMessageService.Matches(List.of("111.000002"), false));
            }
        }
    }

    private static SlackMessageService.History historyOf(String team) {
        return new SlackMessageService.History(7L, team, "C1", null, "100.0");
    }

    @Test
    void shouldKeepRestoreHistoryIncompleteWhenAMatchingPostHasNoAuthor() throws Exception {
        try (MockWebServer api = new MockWebServer()) {
            api.start();
            api.enqueue(json("""
                {"ok":true,"messages":[{"ts":"110.000001","text":"marker"}]}
                """));
            restoreFindsTheBot();
            var config = localConfig(api);

            try (var local = localMessages(config)) {
                assertThat(local.readOwnMessages(
                                historyOf("T1"), ConnectionPurpose.RESTORE_READBACK, m -> "marker".equals(m.getText())))
                        .isEqualTo(new SlackMessageService.Matches(List.of(), true));
            }
        }
    }

    @Test
    void shouldRefuseRestoreHistoryWhenTheRecordedTeamHasNoCredential() {
        when(grants.findWithBot(7L, "TOLD", ConnectionPurpose.RESTORE_READBACK)).thenReturn(Optional.empty());

        assertThatThrownBy(
                        () -> service.readOwnMessages(historyOf("TOLD"), ConnectionPurpose.RESTORE_READBACK, m -> true))
                .isInstanceOfSatisfying(
                        SlackSendException.class,
                        error -> assertThat(error.slackError()).isEqualTo("no_active_slack_connection"));
        verify(grants, never()).find(anyLong());
    }

    @Test
    void consentReadbackFindsAnAnnouncementAfterTheFirstPage() throws Exception {
        try (MockWebServer api = new MockWebServer()) {
            var pages = new AtomicInteger();
            api.setDispatcher(new Dispatcher() {
                @Override
                public MockResponse dispatch(RecordedRequest request) {
                    pages.incrementAndGet();
                    return bodyOf(request).contains("cursor=older")
                            ? json(
                                    "{\"ok\":true,\"messages\":[{\"ts\":\"100.000001\",\"text\":\"announcement\"}],\"has_more\":false}")
                            : json(
                                    "{\"ok\":true,\"messages\":[{\"ts\":\"200.0\",\"text\":\"later chat\"}],\"has_more\":true,\"response_metadata\":{\"next_cursor\":\"older\"}}");
                }
            });
            api.start();
            var local = localService(api);
            try {
                var found =
                        local.readWorkspaceMessages(7L, "C1", null, "1.0", m -> "announcement".equals(m.getText()), 20);
                assertThat(found.ts()).containsExactly("100.000001");
                assertThat(pages).hasValue(2);
            } finally {
                local.close();
            }
        }
    }

    @Test
    void completePagedAbsenceCanBeDistinguishedFromABoundedSearch() throws Exception {
        try (MockWebServer api = new MockWebServer()) {
            api.setDispatcher(new Dispatcher() {
                @Override
                public MockResponse dispatch(RecordedRequest request) {
                    return bodyOf(request).contains("cursor=older")
                            ? json("{\"ok\":true,\"messages\":[],\"has_more\":false}")
                            : json(
                                    "{\"ok\":true,\"messages\":[],\"has_more\":true,\"response_metadata\":{\"next_cursor\":\"older\"}}");
                }
            });
            api.start();
            var local = localService(api);
            try {
                assertThat(local.readWorkspaceMessages(7L, "C1", null, "1.0", m -> false, 20))
                        .isEqualTo(new SlackMessageService.Matches(List.of(), false));
                assertThat(local.readWorkspaceMessages(7L, "C1", null, "1.0", m -> false, 1))
                        .isEqualTo(new SlackMessageService.Matches(List.of(), true));
            } finally {
                local.close();
            }
        }
    }

    @Test
    void aThrottledLaterReadbackPageCannotSpendTheWriteFenceBudget() throws Exception {
        try (MockWebServer api = new MockWebServer()) {
            var pages = new AtomicInteger();
            api.setDispatcher(new Dispatcher() {
                @Override
                public MockResponse dispatch(RecordedRequest request) {
                    pages.incrementAndGet();
                    return bodyOf(request).contains("cursor=older")
                            ? new MockResponse.Builder()
                                    .code(429)
                                    .addHeader("Retry-After", "60")
                                    .addHeader("Content-Type", "application/json")
                                    .body("{\"ok\":false,\"error\":\"ratelimited\"}")
                                    .build()
                            : json(
                                    "{\"ok\":true,\"messages\":[],\"has_more\":true,\"response_metadata\":{\"next_cursor\":\"older\"}}");
                }
            });
            api.start();
            var local = localService(api);
            try {
                assertThatThrownBy(() -> local.readWorkspaceMessages(7L, "C1", null, "1.0", m -> false, 20))
                        .isInstanceOf(SlackSendException.class);
                assertThat(pages).hasValue(2);
            } finally {
                local.close();
            }
        }
    }

    @Test
    void aFailureOnALaterReadbackPageCannotProveAbsence() throws Exception {
        try (MockWebServer api = new MockWebServer()) {
            api.setDispatcher(new Dispatcher() {
                @Override
                public MockResponse dispatch(RecordedRequest request) {
                    return bodyOf(request).contains("cursor=older")
                            ? json("{\"ok\":false,\"error\":\"missing_scope\"}")
                            : json(
                                    "{\"ok\":true,\"messages\":[],\"has_more\":true,\"response_metadata\":{\"next_cursor\":\"older\"}}");
                }
            });
            api.start();
            var local = localService(api);
            try {
                assertThatThrownBy(() -> local.readWorkspaceMessages(7L, "C1", null, "1.0", m -> false, 20))
                        .isInstanceOfSatisfying(
                                SlackSendException.class,
                                failure -> assertThat(failure.slackError()).isEqualTo("missing_scope"));
            } finally {
                local.close();
            }
        }
    }
}
