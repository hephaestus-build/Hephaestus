package de.tum.cit.aet.hephaestus.delivery.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ErasureReplyRecord;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ErasureReplyRecord.Outcome;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.SlackReplyDeletion;
import de.tum.cit.aet.hephaestus.delivery.action.ActionAttempt;
import de.tum.cit.aet.hephaestus.delivery.action.ActionEnded;
import de.tum.cit.aet.hephaestus.delivery.action.ActionKind;
import de.tum.cit.aet.hephaestus.delivery.action.ActionResult;
import de.tum.cit.aet.hephaestus.delivery.action.ActionState;
import de.tum.cit.aet.hephaestus.delivery.action.ActionStopReason;
import de.tum.cit.aet.hephaestus.platform.metrics.CoreMetrics;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import tools.jackson.databind.json.JsonMapper;

/** How a reply delete turns each answer of the port into an outbox result and an outcome on the request (#5447 C1). */
class SlackReplyDeleteAdapterTest extends BaseUnitTest {
    private static final String LOCATOR =
            "slack:T0TEAM/D0DM/1700000000.000100?question=0b1c2d3e-0000-4000-8000-000000000001";
    private static final Instant NOW = Instant.parse("2026-12-01T12:00:00Z");

    private final UUID reply = UUID.randomUUID();
    private final SlackReplyDeletion port = mock(SlackReplyDeletion.class);
    private final ErasureReplyRecord replies = mock(ErasureReplyRecord.class);
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final JsonMapper mapper = JsonMapper.builder().build();
    private final AtomicBoolean fenced = new AtomicBoolean();
    private SlackReplyDeleteAdapter adapter;

    @BeforeEach
    void setUp() {
        var beans = new StaticListableBeanFactory();
        beans.addBean("deletion", port);
        adapter = new SlackReplyDeleteAdapter(beans.getBeanProvider(SlackReplyDeletion.class), replies, mapper, meters);
        startedAt(NOW.minus(Duration.ofMinutes(5)));
    }

    private void startedAt(Instant first) {
        lenient()
                .when(replies.begin(reply))
                .thenReturn(Optional.of(
                        new ErasureReplyRecord.Attempt(7L, LOCATOR, first.plus(Duration.ofHours(24)), NOW)));
    }

    private void answers(SlackReplyDeletion.Outcome outcome) {
        when(port.delete(anyLong(), anyString(), any())).thenReturn(outcome);
    }

    private ActionResult attempt(int number) {
        return attempt(number, SlackReplyDeleteQueue.KEY_PREFIX + reply, new SlackReplyDeletion.Payload(reply, null));
    }

    private ActionResult attempt(int number, String key, SlackReplyDeletion.Payload payload) {
        return adapter.execute(new ActionAttempt(
                UUID.randomUUID(),
                7L,
                ActionKind.SLACK_REPLY_DELETE,
                key,
                "v0:key",
                mapper.valueToTree(payload),
                number,
                1L,
                false,
                null,
                proof -> {
                    fenced.set(true);
                    return true;
                },
                null));
    }

    private double counted(String outcome, String code) {
        var counter = meters.find(CoreMetrics.PERSON_DATA_SLACK_REPLY_DELETES)
                .tag("outcome", outcome)
                .tag("code", code)
                .counter();
        return counter == null ? 0 : counter.count();
    }

    /** The server does not start with a payload that the outbox refuses to decode. */
    @Test
    void shouldDeclareAPayloadThatTheOutboxCanDecode() {
        assertThat(adapter.variants()).isNotNull();
    }

    @Test
    void shouldRecordADeletedReplyAsGone() {
        answers(new SlackReplyDeletion.Outcome.Deleted());

        assertThat(attempt(1)).isEqualTo(new ActionResult.Done("deleted"));
        verify(replies).settle(reply, Outcome.DELETED, null);
        assertThat(counted("deleted", "none")).isOne();
    }

    @Test
    void shouldRecordAMessageThatSlackNoLongerHoldsAsGone() {
        answers(new SlackReplyDeletion.Outcome.AlreadyGone());

        assertThat(attempt(1)).isEqualTo(new ActionResult.Done("already_gone"));
        verify(replies).settle(reply, Outcome.ALREADY_GONE, null);
    }

    @Test
    void shouldAskTheFenceJustBeforeTheDeleteLeaves() {
        answers(new SlackReplyDeletion.Outcome.Deleted());
        attempt(1);

        var admit = ArgumentCaptor.forClass(BooleanSupplier.class);
        verify(port).delete(eq(7L), eq(LOCATOR), admit.capture());
        assertThat(fenced).isFalse();
        assertThat(admit.getValue().getAsBoolean()).isTrue();
        assertThat(fenced).isTrue();
    }

    /**
     * Row 4: the app may only have lost sight of the channel, or the message may be in an earlier DM (#5842), so the
     * reply is listed as not confirmed gone.
     */
    @ParameterizedTest
    @ValueSource(strings = {"channel_not_found", "message_not_found"})
    void shouldListAReplyThatSlackDoesNotShow(String code) {
        answers(new SlackReplyDeletion.Outcome.NotDeletable(code));

        assertThat(attempt(1)).isEqualTo(new ActionResult.Failed(ActionStopReason.REJECTED));
        verify(replies).settle(reply, Outcome.NOT_CONFIRMED_GONE, code);
        assertThat(meters.find(CoreMetrics.PERSON_DATA_SLACK_REPLY_DELETES)
                        .tag("code", code)
                        .counter())
                .isNotNull();
    }

    /** Row 5: a final refusal ends at once, with no retry. */
    @ParameterizedTest
    @ValueSource(strings = {"token_revoked", "invalid_auth", "account_inactive", "invalid_locator"})
    void shouldEndAtOnceForAFinalRefusal(String code) {
        answers(new SlackReplyDeletion.Outcome.NotDeletable(code));

        assertThat(attempt(1)).isEqualTo(new ActionResult.Failed(ActionStopReason.REJECTED));
        verify(replies).settle(reply, Outcome.NOT_DELETABLE, code);
        verify(replies, never()).note(any(), anyString());
    }

    /** Rows 6 and 7: "not now" waits, and a connection that may come back counts as "not now" too. */
    @ParameterizedTest
    @ValueSource(strings = {"no_active_slack_connection", "credential_unreadable"})
    void shouldTryAgainWhenTheConnectionMayComeBack(String code) {
        answers(new SlackReplyDeletion.Outcome.NotDeletable(code));

        assertThat(attempt(1)).isEqualTo(new ActionResult.Retry(Duration.ofSeconds(30)));
        verify(replies).note(reply, code);
        verify(replies, never()).settle(any(), any(), any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"silent_mode_engaged", "credential_key_missing", "service_unavailable"})
    void shouldTryAgainAfterATransientAnswer(String code) {
        answers(new SlackReplyDeletion.Outcome.Transient(code, null));

        assertThat(attempt(3)).isEqualTo(new ActionResult.Retry(Duration.ofMinutes(2)));
        verify(replies).note(reply, code);
        assertThat(counted("transient", code)).isOne();
    }

    /** Row 8: a rate limit paces the delete without spending an attempt. */
    @Test
    void shouldWaitAsLongAsSlackAsksForARateLimit() {
        answers(new SlackReplyDeletion.Outcome.Transient("ratelimited", Duration.ofSeconds(90)));

        assertThat(attempt(1)).isEqualTo(new ActionResult.Defer(Duration.ofSeconds(90)));
    }

    /** Row 7: the cap ends every "not now" 24 hours after the first attempt; the reply is listed, never gone. */
    @Test
    void shouldListTheReplyWhenTheRetryWindowEnded() {
        startedAt(NOW.minus(Duration.ofHours(24)));
        answers(new SlackReplyDeletion.Outcome.Transient("credential_key_missing", null));

        assertThat(attempt(40)).isEqualTo(new ActionResult.Failed(ActionStopReason.ATTEMPTS_EXHAUSTED));
        verify(replies).settle(reply, Outcome.DELETE_RETRY_EXHAUSTED, "credential_key_missing");
        assertThat(counted("delete_retry_exhausted", "credential_key_missing")).isOne();
    }

    /** Row 34: no wait reaches past the cap, so the stuck alert's threshold holds. */
    @Test
    void shouldNeverWaitPastTheRetryWindow() {
        startedAt(NOW.minus(Duration.ofHours(24)).plus(Duration.ofMinutes(10)));
        answers(new SlackReplyDeletion.Outcome.Transient("ratelimited", Duration.ofHours(1)));

        assertThat(attempt(5)).isEqualTo(new ActionResult.Defer(Duration.ofMinutes(10)));
    }

    /** Row 28: a delete that a restore brought back past its window still gets one attempt before it ends. */
    @Test
    void shouldAttemptOnceBeforeItEndsARestoredDelete() {
        startedAt(NOW.minus(Duration.ofDays(3)));
        answers(new SlackReplyDeletion.Outcome.Deleted());

        assertThat(attempt(1)).isEqualTo(new ActionResult.Done("deleted"));
    }

    @Test
    void shouldLeaveTheOutcomeToTheHolderWhenTheFenceRefused() {
        answers(new SlackReplyDeletion.Outcome.Transient("not_admitted", null));

        assertThat(attempt(1)).isEqualTo(new ActionResult.Abandoned());
        verify(replies, never()).settle(any(), any(), any());
    }

    /** Row 19: Slack was turned off on this server after the erasure froze the reply. */
    @Test
    void shouldListTheReplyWhenNoSlackConnectionRunsHere() {
        adapter = new SlackReplyDeleteAdapter(
                new StaticListableBeanFactory().getBeanProvider(SlackReplyDeletion.class), replies, mapper, meters);

        assertThat(attempt(1)).isEqualTo(new ActionResult.Failed(ActionStopReason.NOT_CONFIGURED));
        verify(replies).settle(reply, Outcome.NOT_CONFIGURED, "not_configured");
    }

    @Test
    void shouldWithdrawADeleteWhoseRequestCompleted() {
        when(replies.begin(reply)).thenReturn(Optional.empty());

        assertThat(attempt(1)).isEqualTo(new ActionResult.Cancelled(ActionStopReason.WITHDRAWN));
        verifyNoInteractions(port);
    }

    /** Row 9: an exception goes to the outbox's own retry. */
    @Test
    void shouldLeaveAnExceptionToTheOutbox() {
        when(port.delete(anyLong(), anyString(), any())).thenThrow(new IllegalStateException("database"));

        assertThatThrownBy(() -> attempt(1)).isInstanceOf(IllegalStateException.class);
        verify(replies, never()).settle(any(), any(), any());
    }

    @Test
    void shouldCountAnUnknownCodeAsOther() {
        answers(new SlackReplyDeletion.Outcome.NotDeletable("some_new_slack_error"));

        attempt(1);

        verify(replies).settle(reply, Outcome.NOT_DELETABLE, "other");
        assertThat(counted("not_deletable", "other")).isOne();
    }

    private static Stream<Arguments> answersToADeletedQuestion() {
        return Stream.of(
                Arguments.of(new SlackReplyDeletion.Outcome.Deleted(), new ActionResult.Done(null)),
                Arguments.of(new SlackReplyDeletion.Outcome.AlreadyGone(), new ActionResult.Done(null)),
                Arguments.of(
                        new SlackReplyDeletion.Outcome.NotDeletable("cant_delete_message"),
                        new ActionResult.Failed(ActionStopReason.REJECTED)),
                Arguments.of(
                        new SlackReplyDeletion.Outcome.NotDeletable("no_active_slack_connection"),
                        new ActionResult.Cancelled(ActionStopReason.RECIPIENT_UNAVAILABLE)),
                Arguments.of(
                        new SlackReplyDeletion.Outcome.NotDeletable("credential_unreadable"),
                        new ActionResult.Retry(Duration.ofSeconds(30))),
                Arguments.of(
                        new SlackReplyDeletion.Outcome.Transient("silent_mode_engaged", null),
                        new ActionResult.Retry(Duration.ofSeconds(30))),
                Arguments.of(
                        new SlackReplyDeletion.Outcome.Transient("ratelimited", Duration.ofSeconds(90)),
                        new ActionResult.Defer(Duration.ofSeconds(90))),
                Arguments.of(
                        new SlackReplyDeletion.Outcome.Transient("not_admitted", null), new ActionResult.Abandoned()));
    }

    /** No erasure waits for the reply to a deleted question, so its outcome goes to the outbox alone (#5244). */
    @ParameterizedTest
    @MethodSource("answersToADeletedQuestion")
    void shouldEndTheDeleteOfAnAnswerInTheOutboxAlone(SlackReplyDeletion.Outcome outcome, ActionResult expected) {
        answers(outcome);

        assertThat(attempt(1, "slack_reply_delete:" + UUID.randomUUID(), new SlackReplyDeletion.Payload(null, LOCATOR)))
                .isEqualTo(expected);

        verify(port).delete(eq(7L), eq(LOCATOR), any());
        verifyNoInteractions(replies);
        assertThat(meters.find(CoreMetrics.PERSON_DATA_SLACK_REPLY_DELETES).counter())
                .isNull();
    }

    @Test
    void shouldGiveAnActionThatEndedWithoutAnOutcomeOne() {
        adapter.ended(ended(ActionState.UNCERTAIN, ActionStopReason.WRITE_UNCONFIRMED));
        adapter.ended(ended(ActionState.FAILED, ActionStopReason.ATTEMPTS_EXHAUSTED));

        verify(replies).ended(reply, Outcome.NOT_CONFIRMED_GONE);
        verify(replies).ended(reply, Outcome.DELETE_RETRY_EXHAUSTED);
    }

    private ActionEnded ended(ActionState state, ActionStopReason reason) {
        return new ActionEnded(
                UUID.randomUUID(),
                7L,
                ActionKind.SLACK_REPLY_DELETE,
                SlackReplyDeleteQueue.KEY_PREFIX + reply,
                state,
                reason,
                null,
                null,
                false);
    }
}
