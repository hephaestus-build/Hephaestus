package de.tum.cit.aet.hephaestus.context.integrations.slack.commands.conversation;

import static de.tum.cit.aet.hephaestus.testconfig.SlackPostTestSupport.admittedPost;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.slack.api.model.Message;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionAdapter;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionAttempt;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionResult;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionStopReason;
import de.tum.cit.aet.hephaestus.context.commands.action.InactiveWorkspace;
import de.tum.cit.aet.hephaestus.context.commands.action.SlackMessageAdapter;
import de.tum.cit.aet.hephaestus.context.integrations.slack.access.channel.SlackChannelActivation;
import de.tum.cit.aet.hephaestus.context.integrations.slack.access.channel.SlackConsentAnnouncement;
import de.tum.cit.aet.hephaestus.context.integrations.slack.access.channel.SlackConsentBlocks;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackConversationPosts;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackMessageService;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackSendException;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceSummaryFixtures;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.Workspaces;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import tools.jackson.databind.json.JsonMapper;

class SlackConsentDeliveryTest extends BaseUnitTest {
    private static final long WS = 7L;
    private static final String CHANNEL = "C1";
    private static final UUID MARKER = UUID.fromString("f351dd84-23fe-4bec-a737-756f2e841f4f");
    private static final String KEY = "channel:v1:" + "ab".repeat(20);
    private static final String EARLIER_KEY = "channel:v1:" + "cd".repeat(20);
    private final JsonMapper mapper = JsonMapper.builder().build();
    private final Workspaces workspaces = WorkspaceSummaryFixtures.active(WS);

    @Mock
    private SlackMessageService client;

    @Mock
    private SlackChannelActivation activation;

    private ActionAdapter adapter;

    @BeforeEach
    void setUp() {
        adapter = SlackConsentTestSupport.adapter(client, activation, workspaces, mapper);
        lenient().when(activation.isCurrent(eq(WS), any())).thenReturn(true);
        lenient()
                .when(client.lookupConversationDetailed(WS, CHANNEL))
                .thenReturn(new SlackMessageService.ConversationLookup.Found(
                        new SlackMessageService.SlackConversationInfo(CHANNEL, "general", false, true, false)));
    }

    private ActionAttempt attempt(boolean started, boolean retry) {
        if (retry) when(activation.announcementKeys(eq(WS), any())).thenReturn(Set.of(EARLIER_KEY, KEY));
        return new ActionAttempt(
                UUID.randomUUID(),
                WS,
                SlackMessageAdapter.CONSENT,
                SlackConsentAnnouncement.idempotencyKey(WS, 42L),
                KEY,
                mapper.valueToTree(new SlackConsentAnnouncement(CHANNEL, "T1", 11L, 42L, MARKER, "100.0", retry, null)),
                started ? 2 : 1,
                1L,
                started,
                false,
                null,
                proof -> proof.getAsBoolean(),
                null);
    }

    @Test
    void announcementStartsOnlyWhileItsActivationIsHeldAndCurrent() {
        var announcement = new SlackConsentAnnouncement(CHANNEL, "T1", 11L, 42L, MARKER, "100.0", false, null);
        var payload = mapper.valueToTree(announcement);
        assertThat(adapter.sourceIsCurrent(WS, payload, false)).isFalse();
        assertThat(adapter.sourceIsCurrent(WS, payload, true))
                .as("a started announcement is only read back")
                .isTrue();

        when(activation.holdCurrent(WS, announcement)).thenReturn(true);
        assertThat(adapter.sourceIsCurrent(WS, payload, false)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void renewalWritesOnlyWhileTheActivationIsCurrentAndKeepsTheConfirmedPost(boolean current) {
        when(client.isConnected(WS)).thenReturn(true);
        when(client.readWorkspaceMessages(eq(WS), eq(CHANNEL), any(), eq("100.0"), any(), eq(20)))
                .thenReturn(new SlackMessageService.Matches(List.of("101.123456"), false));
        when(activation.holdCurrent(eq(WS), any())).thenReturn(current);
        var updates = new AtomicInteger();
        doAnswer(call -> {
                    BooleanSupplier admit = call.getArgument(5);
                    if (!admit.getAsBoolean()) throw new SlackSendException(WS, CHANNEL, "not_admitted");
                    updates.incrementAndGet();
                    return null;
                })
                .when(client)
                .updateOwnMessage(eq(WS), eq("T1"), eq(CHANNEL), eq("101.123456"), any(), any());

        assertThat(adapter.execute(attempt(true, false))).isEqualTo(new ActionResult.Done("101123456"));

        assertThat(updates).hasValue(current ? 1 : 0);
    }

    private static Message notice(String key) {
        var notice = new Message();
        notice.setMetadata(SlackConversationPosts.noticeMetadata(key));
        return notice;
    }

    @Test
    void confirmedPostCarriesItsTimestampToDomainSettlement() {
        when(client.postAdmitted(eq(WS), argThat(destination -> CHANNEL.equals(destination.channelId())), any()))
                .thenAnswer(admittedPost(invocation -> new SlackMessageService.Posted(CHANNEL, "101.123456")));
        assertThat(adapter.execute(attempt(false, false))).isEqualTo(new ActionResult.Done("101123456"));
        verify(client, never()).updateOwnMessage(anyLong(), any(), any(), any(), any(), any());
        verify(client)
                .postAdmitted(
                        eq(WS),
                        argThat(post -> CHANNEL.equals(post.channelId())
                                && SlackConversationPosts.noticeMetadata(KEY).equals(post.metadata())),
                        any());
    }

    @Test
    void unknownTransportKeepsTheFenceAndReadsBackBeforeAnyFurtherWrite() {
        when(client.postAdmitted(eq(WS), argThat(destination -> CHANNEL.equals(destination.channelId())), any()))
                .thenAnswer(admittedPost(invocation -> {
                    throw new SlackSendException(WS, CHANNEL, "transport_failure");
                }));
        assertThat(adapter.execute(attempt(false, false))).isInstanceOf(ActionResult.Reread.class);
    }

    @Test
    void reclaimedAttemptConfirmsTheStableMetadataWithoutPostingAgain() {
        when(client.isConnected(WS)).thenReturn(true);
        when(client.readWorkspaceMessages(eq(WS), eq(CHANNEL), any(), eq("100.0"), any(), eq(20)))
                .thenAnswer(inv -> {
                    Predicate<Message> matches = inv.getArgument(4);
                    assertThat(matches.test(notice(KEY))).isTrue();
                    assertThat(matches.test(notice(EARLIER_KEY))).isFalse();
                    return new SlackMessageService.Matches(List.of("101.123456"), false);
                });
        assertThat(adapter.execute(attempt(true, false))).isEqualTo(new ActionResult.Done("101123456"));
        verify(client, never()).postAdmitted(eq(WS), any(), any());
    }

    @Test
    void rateLimitDefersThroughTheSharedPostTransport() {
        when(client.postAdmitted(eq(WS), argThat(destination -> CHANNEL.equals(destination.channelId())), any()))
                .thenAnswer(admittedPost(invocation -> {
                    throw new SlackSendException(WS, CHANNEL, "ratelimited", 120_000);
                }));
        assertThat(adapter.execute(attempt(false, false)))
                .isEqualTo(new ActionResult.NotWritten(Duration.ofMinutes(2)));
    }

    @Test
    void explicitRetryFindsAnEarlierConfirmedPostWithoutDuplicatingTheAnnouncement() {
        when(client.isConnected(WS)).thenReturn(true);
        when(client.readWorkspaceMessages(eq(WS), eq(CHANNEL), any(), eq("100.0"), any(), eq(20)))
                .thenAnswer(inv -> {
                    Predicate<Message> matches = inv.getArgument(4);
                    assertThat(matches.test(notice(EARLIER_KEY))).isTrue();
                    assertThat(matches.test(notice(KEY))).isTrue();
                    assertThat(matches.test(notice("channel:v1:" + "ef".repeat(20))))
                            .isFalse();
                    return new SlackMessageService.Matches(List.of("101.123456"), false);
                });
        assertThat(adapter.execute(attempt(false, true))).isEqualTo(new ActionResult.Done("101123456"));
        verify(client, never()).postAdmitted(eq(WS), any(), any());
    }

    @Test
    void shouldNotEnableTheChannelUntilTheEarlierAnnouncementSaysWhatIsReadNow() {
        when(client.isConnected(WS)).thenReturn(true);
        when(client.readWorkspaceMessages(eq(WS), eq(CHANNEL), any(), eq("100.0"), any(), eq(20)))
                .thenReturn(new SlackMessageService.Matches(List.of("101.123456"), false));
        doThrow(new SlackSendException(WS, CHANNEL, "ratelimited", 120_000))
                .doNothing()
                .when(client)
                .updateOwnMessage(
                        eq(WS),
                        eq("T1"),
                        eq(CHANNEL),
                        eq("101.123456"),
                        argThat(message ->
                                SlackConsentBlocks.activationFallbackText().equals(message.fallback())),
                        any());

        assertThat(adapter.execute(attempt(false, true))).isEqualTo(new ActionResult.Reread(Duration.ofMinutes(2)));
        assertThat(adapter.execute(attempt(true, true))).isEqualTo(new ActionResult.Done("101123456"));
        verify(client, never()).postAdmitted(eq(WS), any(), any());
    }

    @Test
    void incompleteReadbackOnExplicitRetryCannotAuthorizeAnotherPost() {
        when(client.isConnected(WS)).thenReturn(true);
        when(client.readWorkspaceMessages(eq(WS), eq(CHANNEL), any(), eq("100.0"), any(), eq(20)))
                .thenReturn(new SlackMessageService.Matches(List.of(), true));
        assertThat(adapter.execute(attempt(false, true))).isInstanceOf(ActionResult.Reread.class);
        verify(client, never()).postAdmitted(eq(WS), any(), any());
    }

    @Test
    void shouldLeaveAnAnnouncementUnconfirmedAfterAnEmptyHistoryOfAStartedWrite() {
        when(client.isConnected(WS)).thenReturn(true);
        when(client.readWorkspaceMessages(eq(WS), eq(CHANNEL), any(), eq("100.0"), any(), eq(20)))
                .thenReturn(new SlackMessageService.Matches(List.of(), false));

        assertThat(adapter.execute(attempt(true, false)))
                .isEqualTo(new ActionResult.Uncertain(ActionStopReason.WRITE_UNCONFIRMED));
        verify(client, never()).postAdmitted(anyLong(), any(), any());
    }

    @Test
    void explicitRetryPostsOnlyAfterReadableHistoryProvesThePreviousAnnouncementAbsent() {
        when(client.isConnected(WS)).thenReturn(true);
        when(client.readWorkspaceMessages(eq(WS), eq(CHANNEL), any(), eq("100.0"), any(), eq(20)))
                .thenReturn(new SlackMessageService.Matches(List.of(), false));
        when(client.postAdmitted(eq(WS), argThat(destination -> CHANNEL.equals(destination.channelId())), any()))
                .thenAnswer(admittedPost(invocation -> new SlackMessageService.Posted(CHANNEL, "102.0")));
        assertThat(adapter.execute(attempt(false, true))).isEqualTo(new ActionResult.Done("102000000"));
    }

    @Test
    void confirmedMissingChannelAfterWriteStaysUncertain() {
        when(client.lookupConversationDetailed(WS, CHANNEL))
                .thenReturn(new SlackMessageService.ConversationLookup.NotFound("channel_not_found"));
        assertThat(adapter.execute(attempt(true, false)))
                .isEqualTo(new ActionResult.Uncertain(ActionStopReason.WRITE_UNCONFIRMED));
    }

    @Test
    void shouldWaitWithTheAnnouncementUntilTheWorkspaceResumes() {
        assertThat(adapter.whileInactive("consent", attempt(false, false).payload()))
                .isEqualTo(InactiveWorkspace.WAITS);
    }

    @Test
    void shouldWaitWithTheAnnouncementWhenTheWorkspaceStopsDuringTheAttempt() {
        when(client.postAdmitted(eq(WS), any(), any())).thenAnswer(_ -> {
            WorkspaceSummaryFixtures.suspend(workspaces, WS);
            throw new SlackSendException(WS, CHANNEL, "no_active_slack_connection");
        });

        assertThat(adapter.execute(attempt(false, false)))
                .isEqualTo(new ActionResult.NotWritten(Duration.ofMinutes(5)));
    }
}
