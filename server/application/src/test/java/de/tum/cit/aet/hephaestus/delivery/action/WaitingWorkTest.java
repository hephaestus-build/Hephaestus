package de.tum.cit.aet.hephaestus.delivery.action;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderReply;
import de.tum.cit.aet.hephaestus.delivery.action.MessageRule.Step;
import de.tum.cit.aet.hephaestus.delivery.adapter.ReviewCommandReplyFixture;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackSendAction;
import de.tum.cit.aet.hephaestus.delivery.spi.ScmCommentReplySink;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.node.JsonNodeFactory;

/**
 * What happens to work that waits. {@link #WORK} has one row for each kind of it, and {@link Happens} one column for
 * each thing that can happen. Whatever happens, the work ends with one effect or with one recorded reason: it is never
 * done twice, and it never repeats for ever. A module adds its work as rows and needs no other column.
 */
class WaitingWorkTest extends BaseUnitTest {
    private static final Instant NOW = Instant.parse("2026-01-01T12:00:00Z");
    private static final Duration WAIT = Duration.ofMinutes(1);
    private static final int MAX_ATTEMPTS = 3;

    // --- The rule for one message ------------------------------------------------------------------------------------

    /** An attempt reports, of at most three. The mark is of this attempt (NOW) or of one before it (EARLIER). */
    @ParameterizedTest(name = "{0} attempt {1}, mark {2}, {3}")
    @CsvSource(textBlock = """
            # Refused, or not now, before any write
            FILE_ISSUE,           1, NONE,    NOT_WRITTEN,      wait
            FILE_ISSUE,           1, NONE,    DEFER,            wait
            FILE_ISSUE,           1, NONE,    RETRY,            wait spent
            EMAIL,                1, NONE,    DEFER,            wait
            # The provider refused the write of this attempt, which proves that it holds nothing
            FILE_ISSUE,           1, NOW,     NOT_WRITTEN,      wait
            FILE_ISSUE,           1, NOW,     RETRY,            wait spent
            EMAIL,                1, NOW,     NOT_WRITTEN,      wait
            EMAIL,                1, NOW,     RETRY,            wait spent
            # A wait after a write that may exist: also when a first call went out and the second was held
            FILE_ISSUE,           1, NOW,     DEFER,            wait read
            FILE_ISSUE,           1, EARLIER, DEFER,            wait read
            EMAIL,                1, NOW,     DEFER,            UNCERTAIN WRITE_UNCONFIRMED
            FILE_ISSUE,           1, NOW,     REREAD,           wait read spent
            # A refusal says nothing about an earlier attempt
            FILE_ISSUE,           2, EARLIER, NOT_WRITTEN,      wait read
            FILE_ISSUE,           2, EARLIER, RETRY,            wait read spent
            # An empty read clears the earlier write for a mentor effect and a channel join
            MENTOR_EFFECT,        2, EARLIER, ABSENT,           wait
            SLACK_JOIN,           2, EARLIER, ABSENT_SPENT,     wait spent
            # An eligible Slack answer can repeat once while its first post stays unconfirmed
            SLACK_POST,           2, EARLIER, ABSENT_SPENT,     wait spent
            # A command reply keeps its mark and reads again
            REVIEW_COMMAND_REPLY, 2, EARLIER, ABSENT,           wait read spent
            # The last attempt
            FILE_ISSUE,           3, NOW,     NOT_WRITTEN,      wait
            FILE_ISSUE,           3, NOW,     DEFER,            wait read
            FILE_ISSUE,           3, NONE,    RETRY,            FAILED ATTEMPTS_EXHAUSTED
            FILE_ISSUE,           3, NOW,     RETRY,            FAILED ATTEMPTS_EXHAUSTED
            FILE_ISSUE,           3, EARLIER, RETRY,            UNCERTAIN WRITE_UNCONFIRMED
            FILE_ISSUE,           3, NOW,     REREAD,           UNCERTAIN WRITE_UNCONFIRMED
            SLACK_JOIN,           3, EARLIER, ABSENT_SPENT,     FAILED ATTEMPTS_EXHAUSTED
            REVIEW_COMMAND_REPLY, 3, EARLIER, ABSENT,           UNCERTAIN WRITE_UNCONFIRMED
            # What an adapter ends
            FILE_ISSUE,           1, NOW,     DONE,             DONE COMPLETED
            FILE_ISSUE,           1, NOW,     UNCERTAIN,        UNCERTAIN WRITE_UNCONFIRMED
            FILE_ISSUE,           1, NOW,     FAILED,           FAILED REJECTED
            FILE_ISSUE,           1, NONE,    CANCELLED,        CANCELLED WITHDRAWN
            # Another attempt holds the message now
            FILE_ISSUE,           1, NOW,     ABANDONED,        nothing
            """)
    void shouldDecideTheStepAfterAnAttempt(ActionKind kind, int attempts, Mark mark, Answer answer, String expected) {
        assertThat(shown(MessageRule.after(message(kind, attempts, mark), answer.result())))
                .isEqualTo(expected);
    }

    @ParameterizedTest
    @CsvSource(textBlock = """
            AVAILABLE,  false, ABSENT_SPENT, wait spent
            AVAILABLE,  false, REREAD,       wait read spent
            REPEATED,   false, ABSENT_SPENT, UNCERTAIN WRITE_UNCONFIRMED
            REMOVED,    false, ABSENT_SPENT, UNCERTAIN WRITE_UNCONFIRMED
            AVAILABLE,  true,  ABSENT_SPENT, UNCERTAIN WRITE_UNCONFIRMED
            INELIGIBLE, false, ABSENT_SPENT, UNCERTAIN WRITE_UNCONFIRMED
            """)
    void shouldPermitOnlyOneFurtherPostOfAnAnswerAfterCompleteHistory(
            MessageRule.SlackRetry retry, boolean restored, Answer answer, String expected) {
        var message = new MessageRule.Message(
                ActionKind.SLACK_POST,
                Wanted.PRESENT,
                2,
                MAX_ATTEMPTS,
                true,
                true,
                Seen.UNKNOWN,
                null,
                null,
                false,
                restored,
                retry,
                NOW);
        assertThat(shown(MessageRule.after(message, answer.result()))).isEqualTo(expected);
    }

    @Test
    void shouldConfirmAnAnswerThatSucceedsAfterTheUpgrade() {
        var attempt = new MessageRule.Message(
                ActionKind.SLACK_POST,
                Wanted.PRESENT,
                3,
                3,
                true,
                false,
                Seen.UNKNOWN,
                NOW,
                null,
                false,
                false,
                MessageRule.SlackRetry.INELIGIBLE,
                NOW);
        assertThat(MessageRule.after(attempt, new ActionResult.Done("receipt")))
                .isEqualTo(new Step.End(ActionState.DONE, ActionStopReason.COMPLETED, Seen.PRESENT));
    }

    @Test
    void shouldKeepTheFirstSlackPostUnconfirmedWhenTheLastReadIsEmpty() {
        var read = message(ActionKind.SLACK_POST, MAX_ATTEMPTS, Mark.EARLIER);
        assertThat(MessageRule.after(read, new ActionResult.Absent(WAIT, true)))
                .isEqualTo(new Step.End(ActionState.UNCERTAIN, ActionStopReason.WRITE_UNCONFIRMED, Seen.UNKNOWN));
    }

    @ParameterizedTest
    @CsvSource({"REJECTED", "SILENCED", "WITHDRAWN", "ATTEMPTS_EXHAUSTED", "EXPIRED", "LEASE_LOST_AFTER_WRITE"})
    void shouldKeepTheFirstSlackPostUnconfirmedWhenTheRepeatStops(ActionStopReason reason) {
        boolean marked = reason == ActionStopReason.REJECTED || reason == ActionStopReason.LEASE_LOST_AFTER_WRITE;
        var retry = new MessageRule.Message(
                ActionKind.SLACK_POST,
                reason == ActionStopReason.WITHDRAWN ? Wanted.NOT_SENT : Wanted.PRESENT,
                MAX_ATTEMPTS,
                MAX_ATTEMPTS,
                marked,
                false,
                Seen.UNKNOWN,
                NOW,
                reason == ActionStopReason.EXPIRED ? NOW : null,
                false,
                false,
                MessageRule.SlackRetry.REPEATED,
                NOW);
        var step = switch (reason) {
            case REJECTED -> MessageRule.after(retry, new ActionResult.Failed(reason));
            case SILENCED, WITHDRAWN -> MessageRule.after(retry, new ActionResult.Cancelled(reason));
            case ATTEMPTS_EXHAUSTED -> MessageRule.after(retry, new ActionResult.Retry(WAIT));
            case EXPIRED, LEASE_LOST_AFTER_WRITE -> MessageRule.due(retry);
            default -> throw new AssertionError(reason);
        };

        assertThat(step)
                .isEqualTo(new Step.End(ActionState.UNCERTAIN, ActionStopReason.WRITE_UNCONFIRMED, Seen.UNKNOWN));
    }

    /** Only a confirmed write answers a pending restore check. Any other end leaves the message to the check. */
    @ParameterizedTest(name = "attempt {0}, mark {1}, {2}")
    @CsvSource(textBlock = """
            1, NOW,     DONE,         DONE COMPLETED
            1, NOW,     UNCERTAIN,    check read
            1, NONE,    UNCERTAIN,    check
            1, NOW,     FAILED,       check
            1, EARLIER, FAILED,       check read
            1, NOW,     CANCELLED,    check
            2, EARLIER, CANCELLED,    check read
            1, NOW,     RETRY,        wait spent
            1, NOW,     DEFER,        wait read
            3, NOW,     DEFER,        wait read
            3, NOW,     RETRY,        check
            3, EARLIER, RETRY,        check read
            3, NOW,     REREAD,       check read
            """)
    void shouldLeaveAnUnconfirmedMessageToItsRestoreCheck(int attempts, Mark mark, Answer answer, String expected) {
        var pending = message(ActionKind.FILE_ISSUE, Wanted.PRESENT, attempts, mark, null, null, Restore.PENDING);

        assertThat(shown(MessageRule.after(pending, answer.result()))).isEqualTo(expected);
    }

    /** No attempt reports: the message waits for its first attempt, or its process stopped and the lease ran out. */
    @ParameterizedTest(name = "{0} {1} attempt {2}, mark {3}, lease {4}, start before {5}, restore {6}")
    @CsvSource(textBlock = """
            FILE_ISSUE, PRESENT, 0, NONE,    NONE, NONE,   NONE,    write
            FILE_ISSUE, PRESENT, 0, NONE,    NONE, AHEAD,  NONE,    write
            FILE_ISSUE, PRESENT, 0, NONE,    NONE, PASSED, NONE,    CANCELLED EXPIRED
            FILE_ISSUE, PRESENT, 0, NONE,    NONE, PASSED, DECIDED, CANCELLED RESTORE_HELD
            FILE_ISSUE, PRESENT, 1, NONE,    LIVE, PASSED, NONE,    wait spent
            FILE_ISSUE, PRESENT, 1, EARLIER, LIVE, NONE,   PENDING, wait read spent
            FILE_ISSUE, PRESENT, 1, NONE,    LOST, NONE,   NONE,    write
            FILE_ISSUE, PRESENT, 1, NONE,    LOST, PASSED, NONE,    CANCELLED EXPIRED
            FILE_ISSUE, PRESENT, 3, NONE,    LOST, NONE,   NONE,    FAILED ATTEMPTS_EXHAUSTED
            FILE_ISSUE, PRESENT, 3, NONE,    LOST, PASSED, NONE,    CANCELLED EXPIRED
            FILE_ISSUE, PRESENT, 1, EARLIER, LOST, NONE,   NONE,    read
            FILE_ISSUE, PRESENT, 1, EARLIER, LOST, PASSED, NONE,    read
            FILE_ISSUE, PRESENT, 3, EARLIER, LOST, NONE,   NONE,    UNCERTAIN LEASE_LOST_AFTER_WRITE
            FILE_ISSUE, PRESENT, 3, EARLIER, LOST, NONE,   PENDING, check read
            FILE_ISSUE, PRESENT, 0, NONE,    NONE, PASSED, PENDING, check
            EMAIL,      PRESENT, 1, NONE,    LOST, NONE,   NONE,    write
            EMAIL,      PRESENT, 1, EARLIER, LOST, NONE,   NONE,    UNCERTAIN LEASE_LOST_AFTER_WRITE
            # A removal deletes again, but never after its last time
            FILE_ISSUE,    GONE, 1, EARLIER, LOST, AHEAD,  NONE, read
            FILE_ISSUE,    GONE, 1, EARLIER, LOST, PASSED, NONE, UNCERTAIN LEASE_LOST_AFTER_WRITE
            MENTOR_EFFECT, GONE, 1, EARLIER, LOST, PASSED, NONE, UNCERTAIN LEASE_LOST_AFTER_WRITE
            MENTOR_EFFECT, PRESENT, 1, EARLIER, LOST, PASSED, NONE, read
            # Its owner withdrew it before the write, so no attempt follows
            FILE_ISSUE, NOT_SENT, 1, NONE,   LIVE, NONE,   NONE, wait spent
            FILE_ISSUE, NOT_SENT, 1, NONE,   LOST, NONE,   NONE, CANCELLED WITHDRAWN
            FILE_ISSUE, NOT_SENT, 3, NONE,   LOST, PASSED, NONE, CANCELLED WITHDRAWN
            """)
    void shouldDecideTheStepOfAMessageThatNoAttemptReportsOn(
            ActionKind kind,
            Wanted wanted,
            int attempts,
            Mark mark,
            Lease lease,
            Start start,
            Restore restore,
            String expected) {
        var message = message(kind, wanted, attempts, mark, lease.until, start.before, restore);

        assertThat(shown(MessageRule.due(message))).isEqualTo(expected);
    }

    /** An adapter threw. */
    @ParameterizedTest(name = "{0}, may have written {1}, limit of {2} s")
    @CsvSource(textBlock = """
            FILE_ISSUE, false,    , RETRY 60
            FILE_ISSUE, false, 300, DEFER 300
            FILE_ISSUE, true,     , REREAD 60
            FILE_ISSUE, true,  300, REREAD 300
            FILE_ISSUE, true,   10, REREAD 60
            EMAIL,      false,    , RETRY 60
            EMAIL,      true,  300, UNCERTAIN
            """)
    void shouldReadBackAfterAnAttemptThatBrokeOff(
            ActionKind kind, boolean mayHaveWritten, @Nullable Integer limit, String expected) {
        var result = MessageRule.brokeOff(kind, mayHaveWritten, WAIT, limit == null ? null : Duration.ofSeconds(limit));

        String shown = switch (result) {
            case ActionResult.Retry(var after) -> "RETRY " + after.toSeconds();
            case ActionResult.Defer(var after) -> "DEFER " + after.toSeconds();
            case ActionResult.Reread(var after) -> "REREAD " + after.toSeconds();
            case ActionResult.Uncertain _ -> "UNCERTAIN";
            default -> result.toString();
        };
        assertThat(shown).isEqualTo(expected);
    }

    @Test
    void shouldLimitWhichKindsCanWriteAgainAfterACompleteRead() {
        var sentAgain = Arrays.stream(ActionKind.values())
                .filter(kind -> Arrays.stream(Answer.values())
                        .map(answer -> MessageRule.after(message(kind, 2, Mark.EARLIER), answer.result()))
                        .anyMatch(step -> step instanceof Step.Wait wait && !wait.keepsMark()));

        assertThat(sentAgain)
                .containsExactlyInAnyOrder(ActionKind.SLACK_POST, ActionKind.MENTOR_EFFECT, ActionKind.SLACK_JOIN);
    }

    /**
     * What was seen after a step. BEFORE is what was seen before the attempt: NOTHING for a first revision, and also
     * UNKNOWN without a mark for a later one, which an earlier revision left.
     */
    @ParameterizedTest(name = "{0} attempt {1}, mark {2}, before {3}, {4}")
    @CsvSource(textBlock = """
            FILE_ISSUE,          1, NOW,     NOTHING, DONE,         PRESENT
            WORK_COMMENT,        1, NOW,     NOTHING, DONE,         PRESENT
            # The provider refused the only write, so nothing is there
            FILE_ISSUE,          1, NOW,     NOTHING, RETRY,        NOTHING
            FILE_ISSUE,          1, NOW,     NOTHING, NOT_WRITTEN,  NOTHING
            FILE_ISSUE,          1, NOW,     NOTHING, FAILED,       NOTHING
            FILE_ISSUE,          3, NOW,     NOTHING, RETRY,        NOTHING
            # The refusal says nothing about an earlier attempt or an earlier revision
            FILE_ISSUE,          2, EARLIER, UNKNOWN, RETRY,        UNKNOWN
            FILE_ISSUE,          2, EARLIER, UNKNOWN, FAILED,       UNKNOWN
            SLACK_NOTICE,        1, NOW,     UNKNOWN, NOT_WRITTEN,  UNKNOWN
            SLACK_NOTICE,        1, NOW,     UNKNOWN, FAILED,       UNKNOWN
            SLACK_NOTICE,        1, NONE,    UNKNOWN, CANCELLED,    UNKNOWN
            # Nobody knows
            FILE_ISSUE,          1, NOW,     NOTHING, DEFER,        UNKNOWN
            FILE_ISSUE,          1, NOW,     NOTHING, REREAD,       UNKNOWN
            FILE_ISSUE,          1, NOW,     NOTHING, UNCERTAIN,    UNKNOWN
            EMAIL,               1, NOW,     NOTHING, DEFER,        UNKNOWN
            FILE_ISSUE,          1, NONE,    NOTHING, DEFER,        NOTHING
            # A complete read can permit another write without resolving the first
            SLACK_POST,          2, EARLIER, UNKNOWN, ABSENT_SPENT, UNKNOWN
            MENTOR_EFFECT,       2, EARLIER, UNKNOWN, ABSENT,       NOTHING
            SLACK_JOIN,          3, EARLIER, UNKNOWN, ABSENT_SPENT, NOTHING
            REVIEW_COMMAND_REPLY, 2, EARLIER, UNKNOWN, ABSENT,      UNKNOWN
            """)
    void shouldSayWhatWasSeenAtTheProvider(
            ActionKind kind, int attempts, Mark mark, Seen before, Answer answer, Seen expected) {
        var message = new MessageRule.Message(
                kind,
                Wanted.PRESENT,
                attempts,
                MAX_ATTEMPTS,
                mark != Mark.NONE,
                mark == Mark.EARLIER,
                before,
                null,
                null,
                false,
                false,
                MessageRule.SlackRetry.AVAILABLE,
                NOW);
        Seen seen = switch (MessageRule.after(message, answer.result())) {
            case Step.Wait wait -> wait.seen();
            case Step.End end -> end.seen();
            case null, default -> throw new AssertionError("The attempt ends or waits");
        };

        assertThat(seen).isEqualTo(expected);
    }

    /**
     * A new revision has no mark. While an earlier one may have arrived, each of its attempts looks before the write. Its
     * own unclear write then follows the rule of the kind: it is read back, never repeated by itself.
     */
    @ParameterizedTest(name = "mark {0}, seen {1}")
    @CsvSource(textBlock = """
            false, NOTHING, write
            false, UNKNOWN, look
            false, PRESENT, look
            true,  UNKNOWN, read
            """)
    void shouldLookBeforeTheWriteOfALaterRevision(boolean mark, Seen seen, String expected) {
        assertThat(shown(MessageRule.begin(mark, seen))).isEqualTo(expected);
    }

    /**
     * A withdrawn message has no mark, so its attempt wrote nothing and it ends, whatever the attempt reports. DONE can
     * come from a look that found an earlier revision, so then nobody knows what is there.
     */
    @ParameterizedTest
    @EnumSource(Answer.class)
    void shouldEndAWithdrawnMessageWhateverItsAttemptReports(Answer answer) {
        var withdrawn = message(ActionKind.FILE_ISSUE, Wanted.NOT_SENT, 1, Mark.NONE, null, null, Restore.NONE);

        assertThat(MessageRule.after(withdrawn, answer.result()))
                .isEqualTo(
                        switch (answer) {
                            case ABANDONED -> null;
                            case DONE -> new Step.End(ActionState.CANCELLED, ActionStopReason.WITHDRAWN, Seen.UNKNOWN);
                            default -> new Step.End(ActionState.CANCELLED, ActionStopReason.WITHDRAWN, Seen.NOTHING);
                        });
    }

    private enum Mark {
        NONE,
        NOW,
        EARLIER
    }

    private enum Lease {
        NONE(null),
        LIVE(NOW.plusSeconds(1)),
        LOST(NOW);

        private final @Nullable Instant until;

        Lease(@Nullable Instant until) {
            this.until = until;
        }
    }

    private enum Start {
        NONE(null),
        AHEAD(NOW.plusSeconds(1)),
        PASSED(NOW);

        private final @Nullable Instant before;

        Start(@Nullable Instant before) {
            this.before = before;
        }
    }

    private enum Restore {
        NONE,
        PENDING,
        DECIDED
    }

    private enum Answer {
        DONE,
        RETRY,
        NOT_WRITTEN,
        DEFER,
        REREAD,
        ABSENT,
        ABSENT_SPENT,
        UNCERTAIN,
        FAILED,
        CANCELLED,
        ABANDONED;

        private ActionResult result() {
            return switch (this) {
                case DONE -> new ActionResult.Done("ref");
                case RETRY -> new ActionResult.Retry(WAIT);
                case NOT_WRITTEN -> new ActionResult.NotWritten(WAIT);
                case DEFER -> new ActionResult.Defer(WAIT);
                case REREAD -> new ActionResult.Reread(WAIT);
                case ABSENT -> new ActionResult.Absent(WAIT, false);
                case ABSENT_SPENT -> new ActionResult.Absent(WAIT, true);
                case UNCERTAIN -> new ActionResult.Uncertain(ActionStopReason.WRITE_UNCONFIRMED);
                case FAILED -> new ActionResult.Failed(ActionStopReason.REJECTED);
                case CANCELLED -> new ActionResult.Cancelled(ActionStopReason.WITHDRAWN);
                case ABANDONED -> new ActionResult.Abandoned();
            };
        }
    }

    private static MessageRule.Message message(ActionKind kind, int attempts, Mark mark) {
        return message(kind, Wanted.PRESENT, attempts, mark, null, null, Restore.NONE);
    }

    private static MessageRule.Message message(
            ActionKind kind,
            Wanted wanted,
            int attempts,
            Mark mark,
            @Nullable Instant leasedUntil,
            @Nullable Instant startBefore,
            Restore restore) {
        return new MessageRule.Message(
                kind,
                wanted,
                attempts,
                MAX_ATTEMPTS,
                mark != Mark.NONE,
                mark == Mark.EARLIER,
                mark == Mark.EARLIER ? Seen.UNKNOWN : Seen.NOTHING,
                leasedUntil,
                startBefore,
                restore == Restore.PENDING,
                restore != Restore.NONE,
                MessageRule.SlackRetry.AVAILABLE,
                NOW);
    }

    /** {@code read}: the next attempt reads first. {@code spent}: the attempt counts. */
    private static String shown(@Nullable Step step) {
        return switch (step) {
            case null -> "nothing";
            case Step.Write _ -> "write";
            case Step.LookFirst _ -> "look";
            case Step.ReadFirst _ -> "read";
            case Step.Wait wait when wait.keepsMark() && wait.seen() != Seen.UNKNOWN -> "a mark that is not unknown";
            case Step.Check check
            when check.keepsMark() && check.seen() != Seen.UNKNOWN -> "a mark that is not unknown";
            case Step.Wait wait -> "wait" + (wait.keepsMark() ? " read" : "") + (wait.counts() ? " spent" : "");
            case Step.Check check -> "check" + (check.keepsMark() ? " read" : "");
            case Step.End end -> end.state() + " " + end.reason();
        };
    }

    // --- The table ---------------------------------------------------------------------------------------------------

    /** The columns. A stop is a process that ends there. */
    enum Happens {
        CALLED_TWICE,
        STOPPED_BEFORE_THE_WRITE,
        STOPPED_BEFORE_THE_WRITE_ARRIVED,
        STOPPED_AFTER_THE_WRITE_ARRIVED,
        FAILURE_THAT_PASSES,
        FAILURE_THAT_NEVER_PASSES,
        /** A write of the last release was under way when the new one started. */
        ROW_OF_THE_LAST_RELEASE
    }

    /**
     * @param effects how often the effect exists
     * @param end how the work ended, with the recorded reason
     * @param attempts how often it was tried
     */
    record Ending(int effects, String end, int attempts) {}

    /**
     * One row.
     *
     * @param name a kind of work that waits
     * @param run plays the column and returns how the work ended
     * @param limit the most attempts it may take
     * @param expected the end in each column
     */
    record Work(String name, Function<Happens, Ending> run, int limit, Map<Happens, Expected> expected) {}

    record Expected(int effects, String end) {}

    private static final String COMPLETED = "DONE COMPLETED";
    private static final String REJECTED = "FAILED REJECTED";
    private static final String UNCONFIRMED = "UNCERTAIN WRITE_UNCONFIRMED";

    /**
     * Messages. The names in a key say which values of the adapter make it. A message whose adapter hides these values
     * behind services stands here with a copy of them, so a fault in that adapter does not show here.
     */
    private static final List<Work> WORK = Stream.of(
                    new Sent(ActionKind.EMAIL, "email:<notice>:<address>")
                            .lost(0, "UNCERTAIN LEASE_LOST_AFTER_WRITE")
                            .never(new ActionResult.Failed(ActionStopReason.REJECTED), REJECTED),
                    new Sent(ActionKind.FILE_ISSUE, "issue:<marker>")
                            // A read that finds nothing proves nothing, so the next attempt reads again.
                            .notFound(new ActionResult.Reread(WAIT))
                            .lost(0, UNCONFIRMED)
                            .never(new ActionResult.Failed(ActionStopReason.REJECTED), REJECTED),
                    // Its copies record a refusal and an absence. The action only says that the send is over.
                    new Sent(FeedbackSendAction.POST, "work:v1:<developer>:<work>:<problems>:<generation>")
                            .notFound(new ActionResult.Done(null))
                            .lost(0, COMPLETED)
                            .never(new ActionResult.Done(null), COMPLETED),
                    new Sent(ActionKind.REVIEW_COMMAND_REPLY, "review-command:<workspace>:<provider>:<command>")
                            .through(AnswersOnTheWork::new)
                            .lost(0, UNCONFIRMED)
                            .never(new ActionResult.Cancelled(ActionStopReason.WITHDRAWN), "CANCELLED WITHDRAWN"),
                    new Sent(FeedbackSendAction.EDIT, "work:v1:<developer>:<work>:<problems>:<generation>")
                            .repeats()
                            .lost(1, COMPLETED)
                            .never(new ActionResult.Done(null), COMPLETED),
                    new Sent(FeedbackSendAction.RETRACT, "<feedback>:<time>:RETRACT")
                            .repeats()
                            .lost(1, COMPLETED)
                            .never(new ActionResult.Done(null), COMPLETED),
                    new Sent(ActionKind.RESOLVE_FEEDBACK_THREAD, "<thread>:<generation>:<RESOLVE or REOPEN>")
                            .repeats()
                            .lost(1, COMPLETED)
                            .never(new ActionResult.Failed(ActionStopReason.REJECTED), REJECTED),
                    new Sent(ActionKind.SLACK_POST, "slack:<team>:<channel>:<question>")
                            .notFound(new ActionResult.Absent(WAIT, true))
                            .lost(1, COMPLETED)
                            .never(new ActionResult.Failed(ActionStopReason.REJECTED), REJECTED),
                    new Sent(ActionKind.SLACK_NOTICE, "slack_notice:<workspace>:<source>")
                            .notFound(new ActionResult.Uncertain(ActionStopReason.WRITE_UNCONFIRMED))
                            .lost(0, UNCONFIRMED)
                            .never(new ActionResult.Failed(ActionStopReason.REJECTED), REJECTED),
                    new Sent(ActionKind.MENTOR_EFFECT, "slack:<team>:<channel>:<source>")
                            .notFound(new ActionResult.Absent(WAIT, false))
                            .lost(1, COMPLETED)
                            .never(new ActionResult.Failed(ActionStopReason.REJECTED), REJECTED),
                    new Sent(ActionKind.SLACK_JOIN, "slack_join:<workspace>:<channel>:<request>")
                            .repeats()
                            .notFound(new ActionResult.Absent(Duration.ZERO, true))
                            .lost(1, COMPLETED)
                            .never(new ActionResult.Failed(ActionStopReason.REJECTED), REJECTED),
                    new Sent(ActionKind.SLACK_CONSENT, "slack_consent:<workspace>:<request>")
                            .notFound(new ActionResult.Uncertain(ActionStopReason.WRITE_UNCONFIRMED))
                            .lost(0, UNCONFIRMED)
                            .never(new ActionResult.Failed(ActionStopReason.REJECTED), REJECTED))
            .map(Sent::row)
            .toList();

    @Test
    void shouldHaveOneRowForEachKindOfMessage() {
        assertThat(WORK)
                .extracting(Work::name)
                .containsAll(Arrays.stream(ActionKind.values())
                        .filter(kind -> kind != ActionKind.WORK_COMMENT)
                        .map(ActionKind::name)
                        .toList())
                .contains("WORK_COMMENT POST", "WORK_COMMENT EDIT", "WORK_COMMENT RETRACT")
                .doesNotHaveDuplicates();
        assertThat(WORK).allSatisfy(work -> assertThat(work.expected()).containsOnlyKeys(Happens.values()));
    }

    static Stream<Arguments> cells() {
        return WORK.stream()
                .flatMap(
                        work -> Arrays.stream(Happens.values()).map(column -> Arguments.of(work.name(), column, work)));
    }

    @ParameterizedTest(name = "{0}: {1}")
    @MethodSource("cells")
    void shouldEndWithOneEffectOrOneRecordedReason(String name, Happens column, Work work) {
        var ending = work.run().apply(column);

        assertThat(ending.effects()).as("effects").isLessThanOrEqualTo(1);
        assertThat(ending.attempts()).as("attempts").isLessThanOrEqualTo(work.limit());
        assertThat(new Expected(ending.effects(), ending.end()))
                .isEqualTo(work.expected().get(column));
    }

    // --- How a message plays a column --------------------------------------------------------------------------------

    /** The process ended here. No attempt reports, and the lease runs out. */
    private static final class Stopped extends RuntimeException {
        private static final long serialVersionUID = 1L;
    }

    /** The provider will refuse this message each time. */
    private static final class Refused extends RuntimeException {
        private static final long serialVersionUID = 1L;
    }

    /** A provider in memory. What happens to the write happens once, except a refusal that never passes. */
    private static final class Tool {
        private final Happens column;
        private final boolean keepsOne;
        private final List<String> holds = new ArrayList<>();
        private boolean happened;

        Tool(Happens column, boolean keepsOne) {
            this.column = column;
            this.keepsOne = keepsOne;
        }

        boolean refusesAlways() {
            return column == Happens.FAILURE_THAT_NEVER_PASSES;
        }

        void stopBeforeTheWrite() {
            if (first(Happens.STOPPED_BEFORE_THE_WRITE)) throw new Stopped();
        }

        void write(String key) {
            if (refusesAlways()) throw new Refused();
            if (first(Happens.FAILURE_THAT_PASSES))
                throw new IllegalStateException("limited", new ProviderReply.ThrottleException(NOW));
            if (first(Happens.STOPPED_BEFORE_THE_WRITE_ARRIVED)) throw new Stopped();
            if (!keepsOne || !holds.contains(key)) holds.add(key);
            if (first(Happens.STOPPED_AFTER_THE_WRITE_ARRIVED)) throw new Stopped();
        }

        private boolean first(Happens now) {
            if (happened || column != now) return false;
            happened = true;
            return true;
        }
    }

    /** What the table needs of an adapter: what it queues, and how it answers. */
    private interface Adapter {
        ActionRequest request();

        ActionResult execute(ActionAttempt attempt);
    }

    /** One message as plain values, taken from its adapter. */
    private static final class Sent {
        private final ActionKind kind;
        private final @Nullable FeedbackSendAction operation;
        private final String key;
        /** Writing it again changes nothing. */
        private boolean repeats;
        /** The answer after a read that finds nothing; null when the adapter writes again. */
        private @Nullable ActionResult notFound;

        private ActionResult never = new ActionResult.Failed(ActionStopReason.REJECTED);
        private String neverEnds = REJECTED;
        private Expected lost = new Expected(1, COMPLETED);
        private Function<Tool, Adapter> through = tool -> new Described(this, tool);

        Sent(ActionKind kind, String key) {
            this(kind, null, key);
        }

        /** A comment on the work. */
        Sent(FeedbackSendAction operation, String key) {
            this(ActionKind.WORK_COMMENT, operation, key);
        }

        private Sent(ActionKind kind, @Nullable FeedbackSendAction operation, String key) {
            this.kind = kind;
            this.operation = operation;
            this.key = key;
        }

        Sent repeats() {
            repeats = true;
            return this;
        }

        Sent notFound(ActionResult answer) {
            notFound = answer;
            return this;
        }

        /** The end when the process stopped after the mark, and nothing arrived. */
        Sent lost(int effects, String end) {
            lost = new Expected(effects, end);
            return this;
        }

        /** The answer to a refusal that never passes, and the end that follows. */
        Sent never(ActionResult answer, String end) {
            never = answer;
            neverEnds = end;
            return this;
        }

        /** Uses the adapter of production. */
        Sent through(Function<Tool, Adapter> adapter) {
            through = adapter;
            return this;
        }

        Work row() {
            var once = new Expected(1, COMPLETED);
            var arrived = kind.atMostOnce() ? new Expected(1, "UNCERTAIN LEASE_LOST_AFTER_WRITE") : once;
            return new Work(
                    operation == null ? kind.name() : kind + " " + operation,
                    column -> play(column, new Tool(column, repeats)),
                    MAX_ATTEMPTS,
                    Map.of(
                            Happens.CALLED_TWICE, once,
                            Happens.STOPPED_BEFORE_THE_WRITE, once,
                            Happens.STOPPED_BEFORE_THE_WRITE_ARRIVED, lost,
                            Happens.STOPPED_AFTER_THE_WRITE_ARRIVED, arrived,
                            Happens.FAILURE_THAT_PASSES, once,
                            Happens.FAILURE_THAT_NEVER_PASSES, new Expected(0, neverEnds),
                            Happens.ROW_OF_THE_LAST_RELEASE, arrived));
        }

        private Ending play(Happens column, Tool tool) {
            var adapter = through.apply(tool);
            // As the outbox does, one row for each key.
            var queued = new HashMap<String, ActionRequest>();
            var request = adapter.request();
            queued.put(request.idempotencyKey(), request);
            if (column == Happens.CALLED_TWICE) {
                var again = adapter.request();
                queued.putIfAbsent(again.idempotencyKey(), again);
            }
            var ends = queued.values().stream()
                    .map(row -> run(row, adapter, tool, column == Happens.ROW_OF_THE_LAST_RELEASE))
                    .toList();
            assertThat(ends).as("one row for one message").hasSize(1);
            return ends.getFirst();
        }
    }

    /** Runs a message to its end as the executor does, with {@link MessageRule} for each step. */
    private static Ending run(ActionRequest request, Adapter adapter, Tool tool, boolean writing) {
        if (writing) tool.holds.add(request.deliveryKey());
        int attempts = writing ? 1 : 0;
        boolean mark = writing;
        Instant leasedUntil = writing ? NOW : null;
        for (int tries = attempts; tries <= 2 * MAX_ATTEMPTS; tries++) {
            var due = MessageRule.due(row(request, attempts, mark, mark, leasedUntil));
            if (due instanceof Step.End end) return new Ending(tool.holds.size(), shown(end), tries);
            assertThat(due).isEqualTo(mark ? new Step.ReadFirst() : new Step.Write());
            attempts++;
            boolean earlier = mark;
            var fence = new Fence(tool, mark);
            ActionResult result;
            try {
                result = adapter.execute(attempt(request, attempts, mark, fence));
            } catch (Stopped _) {
                mark = fence.mark;
                leasedUntil = NOW;
                continue;
            } catch (RuntimeException failure) {
                result = MessageRule.brokeOff(request.kind(), fence.mark, WAIT, null);
            }
            var step = MessageRule.after(row(request, attempts, fence.mark, earlier, null), result);
            if (step instanceof Step.End end) return new Ending(tool.holds.size(), shown(end), tries + 1);
            assertThat(step).isInstanceOf(Step.Wait.class);
            var wait = (Step.Wait) step;
            mark = wait.keepsMark();
            leasedUntil = mark ? NOW : null;
            if (!wait.counts()) attempts--;
        }
        return new Ending(tool.holds.size(), "repeats for ever", Integer.MAX_VALUE);
    }

    private static final class Fence implements ActionAttempt.Fence {
        private final Tool tool;
        private boolean mark;

        Fence(Tool tool, boolean mark) {
            this.tool = tool;
            this.mark = mark;
        }

        @Override
        public boolean beginWrite(BooleanSupplier additionalProof) {
            tool.stopBeforeTheWrite();
            if (!additionalProof.getAsBoolean()) return false;
            mark = true;
            return true;
        }
    }

    private static MessageRule.Message row(
            ActionRequest request, int attempts, boolean mark, boolean earlier, @Nullable Instant leasedUntil) {
        return new MessageRule.Message(
                request.kind(),
                request.wanted(),
                attempts,
                MAX_ATTEMPTS,
                mark,
                earlier,
                earlier ? Seen.UNKNOWN : Seen.NOTHING,
                leasedUntil,
                null,
                false,
                false,
                MessageRule.SlackRetry.AVAILABLE,
                NOW);
    }

    private static ActionAttempt attempt(ActionRequest request, int attempt, boolean mark, ActionAttempt.Fence fence) {
        return new ActionAttempt(
                UUID.randomUUID(),
                request.workspaceId(),
                request.kind(),
                request.idempotencyKey(),
                request.deliveryKey(),
                request.payload(),
                attempt,
                attempt,
                mark,
                false,
                null,
                fence,
                null);
    }

    /** Answers as the plain values of its message say. */
    private record Described(Sent message, Tool tool) implements Adapter {
        @Override
        public ActionRequest request() {
            return ActionRequest.keyedByIdempotency(
                    message.kind,
                    message.kind.instanceLevel() ? null : 2L,
                    message.key,
                    message.key,
                    JsonNodeFactory.instance.objectNode(),
                    new ActionRequest.Options(
                            null,
                            MAX_ATTEMPTS,
                            null,
                            null,
                            message.operation == null
                                    ? ActionTestSupport.fixtureScope(message.kind)
                                    : ActionTestSupport.fixtureScope(message.operation),
                            message.operation));
        }

        @Override
        public ActionResult execute(ActionAttempt attempt) {
            if (attempt.writeStarted()) {
                if (tool.holds.contains(attempt.deliveryKey())) return new ActionResult.Done("found");
                if (message.notFound != null) return message.notFound;
            }
            if (!attempt.fence().beginWrite()) return new ActionResult.Abandoned();
            try {
                tool.write(attempt.deliveryKey());
                return new ActionResult.Done("written");
            } catch (Refused _) {
                return message.never;
            } catch (IllegalStateException _) {
                return new ActionResult.NotWritten(WAIT);
            }
        }
    }

    /** The adapter of production over a pull request in memory. A deleted command is the refusal that never passes. */
    private static final class AnswersOnTheWork implements Adapter, ScmCommentReplySink {
        private final Tool tool;
        private final ActionAdapter adapter = ReviewCommandReplyFixture.adapter(this);

        AnswersOnTheWork(Tool tool) {
            this.tool = tool;
        }

        @Override
        public ActionRequest request() {
            return ReviewCommandReplyFixture.request(this);
        }

        @Override
        public ActionResult execute(ActionAttempt attempt) {
            return adapter.execute(attempt);
        }

        @Override
        public IntegrationKind kind() {
            return IntegrationKind.GITHUB;
        }

        @Override
        public Target read(long workspaceId, ConnectionPurpose purpose, String address, String command, String marker) {
            boolean posted = tool.holds.stream().anyMatch(key -> marker.equals(DeliveryKeys.replyMarker(key)));
            return new Target("pull request", null, !tool.refusesAlways(), posted ? "comment" : null);
        }

        @Override
        public String reply(long workspaceId, Target target, String body) {
            tool.write(DeliveryKeys.parseWorkMarkers(body).getFirst().key());
            return "comment";
        }
    }
}
