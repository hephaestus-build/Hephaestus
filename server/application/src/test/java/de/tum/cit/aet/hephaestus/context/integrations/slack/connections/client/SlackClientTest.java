package de.tum.cit.aet.hephaestus.context.integrations.slack.connections.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.slack.api.SlackConfig;
import com.slack.api.methods.SlackApiException;
import de.tum.cit.aet.hephaestus.accounts.account.spi.AccountMembershipQuery;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageGrant;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageTeam;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageUse;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.context.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionDispatcher;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionHandler;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionInput;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionInput.Reach;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionVersion;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.DirectReplies;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration.Operation;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply.ThrottleException;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests;
import de.tum.cit.aet.hephaestus.context.connections.integrations.UnconfirmedAction;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackCalls.Call;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackRequests;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.credential.SlackGrants;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.credential.SlackTokenAnswer;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.credential.SlackTokenAnswers;
import de.tum.cit.aet.hephaestus.context.sync.MutableClock;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackAccess;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackThreadRepository;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.item.SlackReplies;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.webhook.SlackMessageEvents;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import mockwebserver3.MockResponse;
import mockwebserver3.MockWebServer;
import mockwebserver3.SocketEffect;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class SlackClientTest extends BaseUnitTest {
    private static final MessageGrant GRANT = new MessageGrant(7L, 42L, "T1", 3L, ConnectionPurpose.WORK, null);
    private static final Call<Boolean> PAGE = methods ->
            methods.conversationsHistory(request -> request.channel("C1")).isOk();
    private static final Call<Boolean> MEMBER =
            methods -> methods.usersInfo(request -> request.user("U1")).isOk();

    private final SlackGrants grants = mock(SlackGrants.class);
    private final SlackTokenAnswers answers = mock(SlackTokenAnswers.class);
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final MutableClock clock = MutableClock.atFixedInstant();
    private MockWebServer api;
    private SlackClient calls;

    @BeforeEach
    void setUp() throws Exception {
        api = new MockWebServer();
        api.start();
        calls = clientOf(LocalSlack.configOf(api.url("/").toString()));
    }

    private Requests.ConnectionClient connection(Set<Operation> allowed) {
        var receiver = new Requests.Receiver(7, 42);
        var grant = new MessageGrant(7, 42, "T1", 3, ConnectionPurpose.WORK, "UBOT");
        when(grants.findWithBot(7, 42, "T1", ConnectionPurpose.WORK)).thenReturn(Optional.of(grant));
        when(grants.token(grant)).thenReturn(token("xoxb-test"));
        var transport = new SlackProviderTransport(grants, calls)
                .bind(
                        receiver,
                        9,
                        URI.create("https://slack.com"),
                        "T1",
                        new ConnectionVersion(3, 1),
                        allowed,
                        Optional.empty());
        return new Requests.ConnectionClient(receiver, transport, SlackRequests.READS);
    }

    @Test
    void shouldStartOnlyAtThePermittedMemberAndRequireADirectChannelReceipt() throws Exception {
        var client = connection(Set.of());
        var dispatcher = new ActionDispatcher(
                new SlackReplies(mock(SlackAccess.class), mock(SlackThreadRepository.class), workspace -> Set.of())
                        .declarations(),
                key -> Optional.empty());
        var start = new UnconfirmedAction<>(
                client.principal(),
                "slack.direct",
                "first",
                "receipt",
                new ActionInput.DirectMessage(17, "ULEE", "See the review"));
        assertThatThrownBy(() -> dispatcher.perform(start, client, operation -> {
                    throw new SecurityException();
                }))
                .isInstanceOf(SecurityException.class);
        var channel = new UnconfirmedAction<>(
                client.principal(),
                "slack.direct",
                "second",
                "receipt2",
                new ActionInput.DirectMessage(17, "CDEVELOPMENT", "Private"));
        var writes = new ArrayList<String>();
        assertThatThrownBy(() -> dispatcher.perform(channel, client, writes::add))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(api.getRequestCount()).isZero();

        api.enqueue(answer("{\"ok\":true,\"channel\":\"D1\",\"ts\":\"1790000001.000002\"}"));
        assertThat(dispatcher.perform(start, client, writes::add))
                .isEqualTo(new ActionHandler.Performed(List.of(new ActionHandler.Location("1790000001.000002", "D1"))));
        assertThat(writes).containsExactly("chat.postMessage");
        var first = api.takeRequest();
        assertThat(first.getUrl().encodedPath()).endsWith("/chat.postMessage");
        assertThat(Objects.requireNonNull(first.getBody()).utf8())
                .contains("channel=ULEE", "blocks=")
                .doesNotContain("thread_ts=");

        api.enqueue(answer("{\"ok\":true,\"channel\":\"C1\",\"ts\":\"1790000002.000003\"}"));
        assertThatThrownBy(() -> dispatcher.perform(start, client, writes::add))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void shouldAnswerAndCorrectADirectMessageWithChannelReviewsOff() throws Exception {
        var client = connection(Set.of());
        var teams = mock(MessageTeams.class);
        var identities = mock(AccountIdentityQuery.class);
        var members = mock(AccountMembershipQuery.class);
        var token = new ConnectionFencingToken(42, IntegrationKind.SLACK, 3, 1);
        when(teams.findUse(7, 42))
                .thenReturn(new MessageUse(new MessageTeam(7, "T1", "UBOT", token, Instant.EPOCH), false));
        when(members.isActiveMember(7, 17)).thenReturn(true);
        when(identities.resolveActiveAccountId(9L, "ULEE", "T1")).thenReturn(Optional.of(17L));
        var events = new SlackMessageEvents(teams, identities, members, workspace -> Set.of());
        String question = "1790000000.000001";
        var place = new DirectReplies.Place(
                UUID.randomUUID(), client.receiver(), 17, "ULEE", "D1", question, Optional.empty(), question, false);
        var writes = new ArrayList<String>();
        api.enqueue(answer("{\"ok\":true,\"channel\":\"D1\",\"ts\":\"1790000001.000002\"}"));
        var posted = events.deliver(
                client,
                new DirectReplies.Delivery("answer", place, Optional.empty(), Optional.of("Answer")),
                writes::add);
        assertThat(posted).contains("1790000001.000002");
        assertThat(Objects.requireNonNull(api.takeRequest().getBody()).utf8())
                .contains("channel=D1")
                .doesNotContain("thread_ts=");
        api.enqueue(answer("{\"ok\":true}"));
        assertThat(events.deliver(
                        client,
                        new DirectReplies.Delivery("edit", place, posted, Optional.of("Correction")),
                        writes::add))
                .isEqualTo(posted);
        api.enqueue(answer("{\"ok\":true}"));
        assertThat(events.deliver(
                        client, new DirectReplies.Delivery("delete", place, posted, Optional.empty()), writes::add))
                .isEqualTo(posted);
        assertThat(writes).containsExactly("chat.postMessage", "chat.update", "chat.delete");
    }

    @Test
    void shouldSendInsideTheSelectedThreadCorrectInPlaceAndDeleteOnlyTheRecordedReply() throws Exception {
        var client = connection(Set.of(Operation.REPLY, Operation.EDIT));
        var access = mock(SlackAccess.class);
        var threads = mock(SlackThreadRepository.class);
        String root = "1790000000.000001";
        String stamp = "1790000001.000002";
        when(access.inChannel(client.principal(), 14, root))
                .thenReturn(Optional.of(new SlackAccess.Selection(14, 9, "T1", "C1", root, root, false, true)));
        var location = new ActionHandler.Location(stamp, root);
        var posted = new ActionHandler.Performed(List.of(location));
        var declarations = new SlackReplies(access, threads, workspaceId -> Set.of()).declarations();
        var dispatcher = new ActionDispatcher(
                declarations,
                key -> Optional.of(new ActionDispatcher.Recorded(
                        client.principal(), "slack.reply", "answer", "14", Optional.of(root), posted)));
        var reply = new UnconfirmedAction<>(
                client.principal(),
                "slack.reply",
                "answer",
                "receipt",
                new SlackReplies.Post("14", Optional.of(root), "See https://docs.example.org/decision", Reach.THREAD));
        var guard = new ArrayList<String>();
        api.enqueue(answer("{\"ok\":true,\"channel\":\"C1\",\"ts\":\"1790000001.000002\"}"));
        var disabled = connection(Set.of());
        assertThatThrownBy(() -> dispatcher.perform(reply, disabled, guard::add))
                .isInstanceOf(SecurityException.class);
        assertThat(api.getRequestCount()).isZero();
        assertThat(dispatcher.perform(reply, client, guard::add)).isEqualTo(posted);
        var first = api.takeRequest();
        assertThat(first.getUrl().encodedPath()).endsWith("/chat.postMessage");
        assertThat(first.getBody()).isNotNull();
        assertThat(first.getBody().utf8())
                .contains("thread_ts=" + root, "channel=C1", "receipt", "blocks=", "markdown")
                .doesNotContain("reply_broadcast=1");
        var edit = new UnconfirmedAction<>(
                client.principal(),
                "slack.edit",
                "correction",
                "receipt2",
                new SlackReplies.Correction("14", Optional.of(root), "answer", location, "Corrected"));
        api.enqueue(answer("{\"ok\":true}"));
        assertThat(dispatcher.perform(edit, client, guard::add)).isEqualTo(posted);
        assertThat(Objects.requireNonNull(api.takeRequest().getBody()).utf8())
                .contains("ts=" + stamp, "channel=C1", "Corrected", "blocks=", "markdown");
        var other = new UnconfirmedAction<>(
                client.principal(),
                "slack.edit",
                "third",
                "marker",
                new SlackReplies.Correction(
                        "14", Optional.of(root), "answer", new ActionHandler.Location(root, root), "Wrong message"));
        assertThatThrownBy(() -> dispatcher.perform(other, client, guard::add)).isInstanceOf(SecurityException.class);
        api.enqueue(answer("{\"ok\":true}"));
        assertThat(dispatcher.undo(reply, client, guard::add)).isEqualTo(ActionHandler.UndoResult.UNDONE);
        assertThat(Objects.requireNonNull(api.takeRequest().getBody()).utf8()).contains("ts=" + stamp, "channel=C1");
        assertThat(guard).containsExactly("chat.postMessage", "chat.update", "chat.delete");
        // Its other conversations hear what it wrote, as it stands in Slack now.
        var principal = client.principal();
        long workspace = principal.workspace();
        var stored = inOrder(threads);
        stored.verify(threads)
                .keepOwn(
                        workspace,
                        principal.connection(),
                        14,
                        stamp,
                        root,
                        false,
                        "See https://docs.example.org/decision");
        stored.verify(threads).correctOwn(workspace, "T1", "C1", stamp, "Corrected");
        stored.verify(threads).forgetOwn(workspace, "T1", "C1", stamp);
        stored.verifyNoMoreInteractions();
    }

    @ParameterizedTest
    @CsvSource({"TOP,1790000001.000002", "BOTH,1790000000.000001"})
    void shouldShowAnAnswerToTheWholeChannelAsOneMessage(Reach reach, String place) throws Exception {
        var client = connection(Set.of(Operation.REPLY));
        var access = mock(SlackAccess.class);
        var threads = mock(SlackThreadRepository.class);
        String root = "1790000000.000001";
        String stamp = "1790000001.000002";
        when(access.inChannel(client.principal(), 14, root))
                .thenReturn(Optional.of(new SlackAccess.Selection(14, 9, "T1", "C1", root, root, false, true)));
        var posted = new ActionHandler.Performed(List.of(new ActionHandler.Location(stamp, place)));
        var dispatcher = new ActionDispatcher(
                new SlackReplies(access, threads, workspaceId -> Set.of()).declarations(),
                key -> Optional.of(new ActionDispatcher.Recorded(
                        client.principal(), "slack.reply", "answer", "14", Optional.of(root), posted)));
        var reply = new UnconfirmedAction<>(
                client.principal(),
                "slack.reply",
                "answer",
                "receipt",
                new SlackReplies.Post("14", Optional.of(root), "The release is out.", reach));
        // The answer stands in Slack, also when Hephaestus cannot keep its words.
        doThrow(new IllegalStateException())
                .when(threads)
                .keepOwn(anyLong(), anyLong(), anyLong(), any(), any(), anyBoolean(), any());
        api.enqueue(answer("{\"ok\":true,\"channel\":\"C1\",\"ts\":\"" + stamp + "\"}"));
        assertThat(dispatcher.perform(reply, client, _ -> {})).isEqualTo(posted);
        verify(threads)
                .keepOwn(
                        client.principal().workspace(),
                        client.principal().connection(),
                        14,
                        stamp,
                        place,
                        true,
                        "The release is out.");
        var sent = Objects.requireNonNull(api.takeRequest().getBody()).utf8();
        if (reach == Reach.TOP) assertThat(sent).contains("channel=C1").doesNotContain("thread_ts=");
        else assertThat(sent).contains("thread_ts=" + root, "reply_broadcast=1");
        api.enqueue(answer("{\"ok\":true}"));
        assertThat(dispatcher.undo(reply, client, _ -> {})).isEqualTo(ActionHandler.UndoResult.UNDONE);
        assertThat(Objects.requireNonNull(api.takeRequest().getBody()).utf8()).contains("ts=" + stamp, "channel=C1");
    }

    @Test
    void shouldRestrictTheOriginalAndRedirectedImageToSlackAndBoundTheBytes() {
        assertThat(SlackClient.fileOrigin(URI.create("https://files.slack.com/download")))
                .isTrue();
        for (String url : List.of(
                "https://files.slack.com.other.test/",
                "https://files.slack.com@other.test/",
                "http://files.slack.com/",
                "https://files.slack.com:90/"))
            assertThat(SlackClient.fileOrigin(URI.create(url))).isFalse();
        assertThat(SlackClient.imageBytes("png", new byte[] {1, 2, 3})).isEqualTo(ItemParts.Gap.UNSUPPORTED);
        assertThat(SlackClient.imageBytes("jpeg", new byte[ItemParts.MAX_IMAGE_BYTES + 1]))
                .isEqualTo(ItemParts.Gap.TOO_LARGE);
        assertThat(SlackClient.imageBytes("jpg", new byte[] {-1, -40, -1, 1})).isInstanceOf(ItemParts.Image.class);
    }

    @AfterEach
    void tearDown() {
        calls.close();
        api.close();
    }

    @Test
    void shouldReadTheTokenAgainForEachPageAndSendNothingAfterTheConnectionEnded() throws Exception {
        api.enqueue(answer("{\"ok\":true}"));
        api.enqueue(answer("{\"ok\":true}"));
        when(grants.token(GRANT))
                .thenReturn(token("xoxb-first"))
                .thenReturn(token("xoxb-second"))
                .thenThrow(new ConnectionEndedException(7L));

        assertThat(calls.read(GRANT, PAGE)).isTrue();
        assertThat(calls.read(GRANT, PAGE)).isTrue();
        assertThatThrownBy(() -> calls.read(GRANT, PAGE)).isInstanceOf(ConnectionEndedException.class);

        assertThat(api.getRequestCount()).isEqualTo(2);
        assertThat(api.takeRequest().getHeaders().get("Authorization")).isEqualTo("Bearer xoxb-first");
        assertThat(api.takeRequest().getHeaders().get("Authorization")).isEqualTo("Bearer xoxb-second");
    }

    @Test
    void shouldTellTheConnectionWhatSlackSaysAboutTheTokenOfTheCall() throws Exception {
        api.enqueue(answer("{\"ok\":false,\"error\":\"token_revoked\"}"));
        when(grants.token(GRANT)).thenReturn(token("xoxb-first"));

        assertThat(calls.read(GRANT, PAGE)).isFalse();

        verify(answers).answered(7L, "xoxb-first", SlackTokenAnswer.ENDED);
    }

    @Test
    void shouldTellTheConnectionNothingAboutTheTokenOfARestore() throws Exception {
        api.enqueue(answer("{\"ok\":false,\"error\":\"token_revoked\"}"));
        var restoring = new MessageGrant(7L, 42L, "T1", 1L, ConnectionPurpose.RESTORE_READBACK, null);
        when(grants.token(restoring)).thenReturn(token("xoxb-first"));

        assertThat(calls.read(restoring, PAGE)).isFalse();

        verifyNoInteractions(answers);
    }

    @Test
    void shouldHoldBackOnlyTheMethodOfTheTeamThatSlackLimited() throws Exception {
        var other = new MessageGrant(8L, 43L, "T2", 1L, ConnectionPurpose.WORK, null);
        when(grants.token(any())).thenReturn(token("xoxb-first"));
        api.enqueue(limited("60"));
        api.enqueue(answer("{\"ok\":true}"));
        api.enqueue(answer("{\"ok\":true}"));
        api.enqueue(answer("{\"ok\":true}"));

        assertLimited(() -> calls.read(GRANT, PAGE), 60);
        assertThat(calls.read(GRANT, MEMBER)).isTrue();
        assertThat(calls.read(other, PAGE)).isTrue();
        clock.advance(Duration.ofSeconds(59));
        assertLimited(() -> calls.read(GRANT, PAGE), 1);
        assertThat(api.getRequestCount()).isEqualTo(3);

        clock.advance(Duration.ofSeconds(1));
        assertThat(calls.read(GRANT, PAGE)).isTrue();
        assertThat(api.getRequestCount()).isEqualTo(4);
    }

    @Test
    void shouldCountARefusalOnceAndNoCallThatItHoldsBack() {
        when(grants.token(GRANT)).thenReturn(token("xoxb-first"));
        api.enqueue(limited("60"));

        assertLimited(() -> calls.read(GRANT, PAGE), 60);
        assertLimited(() -> calls.read(GRANT, PAGE), 60);

        assertThat(meters.get(SlackConnectionMetricNames.LIMITED)
                        .tag("method", "conversations.history")
                        .counter()
                        .count())
                .isEqualTo(1);
        assertThat(api.getRequestCount()).isOne();
        verifyNoInteractions(answers);
    }

    @Test
    void shouldTellTheLatestWaitOfTheTeamAlone() {
        when(grants.token(GRANT)).thenReturn(token("xoxb-first"));
        api.enqueue(limited("60"));

        assertLimited(() -> calls.read(GRANT, PAGE), 60);

        assertThat(calls.latestLimit("T1"))
                .hasValueSatisfying(limit -> assertThat(limit.throttledUntil())
                        .isEqualTo(clock.instant().plusSeconds(60)));
        assertThat(calls.latestLimit("T")).isEmpty();
        assertThat(calls.latestLimit("T2")).isEmpty();
    }

    @ParameterizedTest
    @CsvSource(
            nullValues = "-",
            value = {"-, 1", "soon, 1", "-5, 1", "0, 0", "7, 7", "99999999999999999999, 86400"})
    void shouldWaitAsLongAsSlackAsksButNoLongerThanADay(@Nullable String retryAfter, long seconds) {
        when(grants.token(GRANT)).thenReturn(token("xoxb-first"));
        var answer = new MockResponse.Builder().code(429);
        if (retryAfter != null) answer.addHeader("Retry-After", retryAfter);
        api.enqueue(answer.build());

        assertLimited(() -> calls.read(GRANT, PAGE), seconds);
    }

    @Test
    void shouldRepeatAReadAfterABrokenConnectionAndAfterAnOutageWithTheTokenOfThatTime() throws Exception {
        when(grants.token(GRANT))
                .thenReturn(token("xoxb-first"))
                .thenReturn(token("xoxb-second"))
                .thenReturn(token("xoxb-third"));
        api.enqueue(new MockResponse.Builder()
                .onResponseStart(new SocketEffect.CloseSocket())
                .build());
        api.enqueue(new MockResponse.Builder().code(503).build());
        api.enqueue(answer("{\"ok\":true}"));

        assertThat(calls.read(GRANT, PAGE)).isTrue();

        for (String token : List.of("xoxb-first", "xoxb-second", "xoxb-third"))
            assertThat(api.takeRequest().getHeaders().get("Authorization")).isEqualTo("Bearer " + token);
    }

    @Test
    void shouldSendAWriteOnceWhenSlackHasAnOutage() {
        when(grants.token(GRANT)).thenReturn(token("xoxb-first"));
        api.enqueue(new MockResponse.Builder().code(503).build());

        assertThatThrownBy(
                        () -> calls.send(GRANT, methods -> methods.conversationsJoin(request -> request.channel("C1"))))
                .isInstanceOf(SlackApiException.class);

        assertThat(api.getRequestCount()).isOne();
    }

    @Test
    void shouldEndAReadThatSlackNeverAnswersWithinTheTimeOfOneCall() {
        when(grants.token(GRANT)).thenReturn(token("xoxb-first"));
        api.enqueue(new MockResponse.Builder()
                .onResponseStart(SocketEffect.Stall.INSTANCE)
                .build());

        var config = LocalSlack.configOf(api.url("/").toString());
        config.setHttpClientCallTimeoutMillis(1000);

        try (var impatient = clientOf(config)) {
            assertThatThrownBy(() -> impatient.read(GRANT, PAGE)).isInstanceOf(IOException.class);
        }

        assertThat(api.getRequestCount()).isOne();
    }

    @Test
    void shouldTellNoConnectionWhatSlackSaysAboutATokenThatNoneStores() throws Exception {
        api.enqueue(answer("{\"ok\":false,\"error\":\"invalid_auth\"}"));

        assertThat(calls.readWith("T1", "xoxb-new", PAGE)).isFalse();

        verifyNoInteractions(answers, grants);
    }

    private SlackClient clientOf(SlackConfig config) {
        return LocalSlack.client(SlackTransport.create(config), grants, answers, meters, clock);
    }

    private void assertLimited(ThrowingCallable call, long seconds) {
        assertThatThrownBy(call)
                .isInstanceOfSatisfying(
                        ThrottleException.class,
                        limited -> assertThat(limited.until())
                                .isEqualTo(clock.instant().plusSeconds(seconds)));
    }

    private static MockResponse limited(String retryAfter) {
        return new MockResponse.Builder()
                .code(429)
                .addHeader("Retry-After", retryAfter)
                .addHeader("Content-Type", "application/json")
                .body("{\"ok\":false,\"error\":\"ratelimited\"}")
                .build();
    }

    private static BearerToken token(String value) {
        return new BearerToken(value, null);
    }

    private static MockResponse answer(String body) {
        return new MockResponse.Builder()
                .addHeader("Content-Type", "application/json")
                .body(body)
                .build();
    }
}
