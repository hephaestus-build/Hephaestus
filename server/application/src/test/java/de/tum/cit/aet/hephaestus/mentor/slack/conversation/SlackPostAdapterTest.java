package de.tum.cit.aet.hephaestus.mentor.slack.conversation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.delivery.action.ActionAttempt;
import de.tum.cit.aet.hephaestus.delivery.action.ActionKind;
import de.tum.cit.aet.hephaestus.delivery.action.ActionResult;
import de.tum.cit.aet.hephaestus.delivery.action.ActionStopReason;
import de.tum.cit.aet.hephaestus.delivery.action.DeliveryKeys.SlackKind;
import de.tum.cit.aet.hephaestus.delivery.egress.EgressGuards;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationSlackMessages;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationSlackReplies;
import de.tum.cit.aet.hephaestus.mentor.conversation.turn.ConversationTurnCompletion;
import de.tum.cit.aet.hephaestus.mentor.slack.messaging.SlackMessageService;
import de.tum.cit.aet.hephaestus.mentor.slack.messaging.SlackSendException;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.ModelLinkHosts;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import tools.jackson.databind.json.JsonMapper;

class SlackPostAdapterTest extends BaseUnitTest {
    private static final long WORKSPACE = 42L;
    private static final UUID ACTION = UUID.fromString("b17d596a-2f85-4cfa-91f5-74caf77b94a7");
    private final JsonMapper mapper = JsonMapper.builder().build();
    private static final UUID QUESTION = UUID.fromString("0d0dbd2c-9a3b-4c1b-9a53-1f1c0f1f6f11");
    private SlackMessageService slack;
    private ConversationSlackMessages messages;
    private ConversationSlackReplies.Payload payload;
    private SlackPostAdapter adapter;

    @BeforeEach
    void setUp() {
        slack = mock(SlackMessageService.class);
        messages = mock(ConversationSlackMessages.class);
        payload = new ConversationSlackReplies.Payload(QUESTION, null, null);
        var beans = new StaticListableBeanFactory(Map.of("slack", slack));
        var replies = mock(ConversationSlackReplies.class);
        when(replies.payload(any())).thenAnswer(_ -> payload);
        adapter = new SlackPostAdapter(
                beans.getBeanProvider(SlackMessageService.class),
                replies,
                messages,
                mock(ConversationTurnCompletion.class),
                mock(ModelLinkHosts.class),
                mapper,
                mock(WorkspaceSummaryQuery.class),
                EgressGuards.open());
    }

    private ActionAttempt attempt(boolean started) {
        return attempt(started, proof -> false);
    }

    private ActionAttempt attempt(boolean started, ActionAttempt.Fence fence) {
        return new ActionAttempt(
                ACTION,
                WORKSPACE,
                ActionKind.SLACK_POST,
                "slack_post:42:1",
                "v0:key",
                mapper.createObjectNode(),
                started ? 2 : 1,
                started ? 2L : 1L,
                started,
                null,
                fence,
                new PersonIdentity(7L, "U1", "T1"));
    }

    @Test
    void shouldWithdrawARetiredDigestNoteThatNeverStartedAWrite() {
        assertThat(adapter.execute(attempt(false))).isEqualTo(new ActionResult.Cancelled(ActionStopReason.WITHDRAWN));
    }

    @Test
    void shouldKeepARetiredDigestNoteUncertainWhenItsWriteStarted() {
        assertThat(adapter.execute(attempt(true)))
                .isEqualTo(new ActionResult.Uncertain(ActionStopReason.WRITE_UNCONFIRMED));
    }

    private enum History {
        FOUND(new ActionResult.Done("200.1")),
        FOUND_TWICE(new ActionResult.Uncertain(ActionStopReason.WRITE_UNCONFIRMED)),
        EMPTY(new ActionResult.Retry(ConversationSlackReplies.REREAD)),
        EMPTY_AFTER_THE_QUESTION_WAS_DELETED(new ActionResult.Cancelled(ActionStopReason.WITHDRAWN)),
        PARTIAL(new ActionResult.Reread(ConversationSlackReplies.REREAD)),
        FOUND_IN_A_PARTIAL_PAGE(FOUND.result),
        UNREADABLE(new ActionResult.Reread(ConversationSlackReplies.REREAD));

        @SuppressWarnings("ImmutableEnumChecker") // Every result is a record without a mutable part.
        private final ActionResult result;

        History(ActionResult result) {
            this.result = result;
        }
    }

    /**
     * A reply whose write started may be in Slack. Only the history decides: a found reply is done, also when its
     * question is gone, only a complete history without it allows another send, and nothing else ends the wait.
     */
    @ParameterizedTest
    @EnumSource(History.class)
    void shouldSettleAStartedReplyFromTheSlackHistoryAlone(History history) {
        payload = reply();
        when(slack.isConnected(WORKSPACE)).thenReturn(true);
        var read = when(slack.readWorkspaceMessages(eq(WORKSPACE), eq("D9"), isNull(), eq("100.1"), any(), eq(1)));
        switch (history) {
            case FOUND -> read.thenReturn(new SlackMessageService.Matches(List.of("200.1"), false));
            case FOUND_IN_A_PARTIAL_PAGE -> read.thenReturn(new SlackMessageService.Matches(List.of("200.1"), true));
            case FOUND_TWICE -> read.thenReturn(new SlackMessageService.Matches(List.of("200.1", "200.2"), false));
            case EMPTY, EMPTY_AFTER_THE_QUESTION_WAS_DELETED -> {
                read.thenReturn(new SlackMessageService.Matches(List.of(), false));
                when(messages.hasQuestion(WORKSPACE, QUESTION)).thenReturn(history == History.EMPTY);
            }
            case PARTIAL -> read.thenReturn(new SlackMessageService.Matches(List.of(), true));
            case UNREADABLE -> read.thenThrow(new SlackSendException(WORKSPACE, "D9", "missing_scope"));
        }

        var result = adapter.execute(attempt(true, _ -> true));
        if (history.result instanceof ActionResult.Done found)
            assertThat(result)
                    .isInstanceOfSatisfying(
                            ActionResult.Done.class,
                            done -> assertThat(done.providerObjectId()).isEqualTo(found.providerObjectId()));
        else assertThat(result).isEqualTo(history.result);
        verify(slack, never()).postAdmitted(anyLong(), any(), any());
    }

    @Test
    void shouldReadNoHistoryWhenAnotherAttemptTookTheStartedReply() {
        payload = reply();
        when(slack.isConnected(WORKSPACE)).thenReturn(true);

        assertThat(adapter.execute(attempt(true, _ -> false))).isEqualTo(new ActionResult.Abandoned());
        verify(slack, never()).readWorkspaceMessages(anyLong(), any(), any(), any(), any(), anyInt());
    }

    private static ConversationSlackReplies.Payload reply() {
        return new ConversationSlackReplies.Payload(
                QUESTION,
                UUID.randomUUID(),
                new ConversationSlackReplies.ReplyRoute("T1", "D9", null, "100.1", SlackKind.ANSWER));
    }
}
