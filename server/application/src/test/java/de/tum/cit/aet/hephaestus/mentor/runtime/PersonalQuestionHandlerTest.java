package de.tum.cit.aet.hephaestus.mentor.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.run.personal.PersonalAttemptCredential;
import de.tum.cit.aet.hephaestus.agentruns.run.personal.PersonalGrant;
import de.tum.cit.aet.hephaestus.agentruns.run.personal.PersonalRoute;
import de.tum.cit.aet.hephaestus.mentor.context.ContextPacket;
import de.tum.cit.aet.hephaestus.mentor.metrics.MentorMetrics;
import de.tum.cit.aet.hephaestus.mentor.spi.BasisRef;
import de.tum.cit.aet.hephaestus.mentor.spi.FrozenRoute;
import de.tum.cit.aet.hephaestus.mentor.spi.PersonalModelCalls;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewModelCalls;
import de.tum.cit.aet.hephaestus.mentor.spi.SourceRef;
import de.tum.cit.aet.hephaestus.mentor.spi.SourceScope;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.spi.DataHandlingTier;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.ObjectMapper;

/** What the handler does with each answer of the model, and when it commits. The transactions are the integration test's. */
class PersonalQuestionHandlerTest extends BaseUnitTest {
    private static final AttemptLease LEASE = new AttemptLease(
            7,
            UUID.randomUUID(),
            UUID.randomUUID(),
            1,
            MentorAttempt.WorkClass.INTERACTIVE,
            3,
            UUID.randomUUID(),
            Instant.parse("2026-12-19T12:00:00Z"));
    private static final PersonalRoute ROUTE = new PersonalRoute(7, 11, 12, DataHandlingTier.CLOUD, 13, 100_000, 4_000);

    private final MentorAttempts attempts = mock(MentorAttempts.class);
    private final PersonalModelCalls calls = mock(PersonalModelCalls.class);
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final PersonalQuestionHandler handler =
            new PersonalQuestionHandler(attempts, calls, new ObjectMapper(), Clock.systemUTC(), meters);

    @BeforeEach
    void setUp() {
        prepared(ROUTE, question("How do I start?"));
        when(attempts.renew(any(), any())).thenReturn(true);
        when(attempts.commit(any(), any())).thenAnswer(call -> {
            Outcome outcome = call.getArgument(1);
            var end = MentorAttempts.End.of(outcome);
            return new CommitResult.Settled(end.attempt(), Objects.requireNonNull(end.request()));
        });
    }

    @Test
    void shouldCommitTheAnswerOnTheAttemptsOwnBasisAndRoute() {
        replies(called("{\"text\": \" Start small. \"}"));

        assertThat(handler.run(LEASE))
                .isEqualTo(new CommitResult.Settled(MentorAttempt.EndReason.ANSWERED, MentorRequest.State.ANSWERED));

        assertThat(committed()).isEqualTo(new Outcome.Answered(new BasisRef(LEASE.attemptId()), "Start small."));
        verify(calls)
                .ask(
                        eq(new PersonalAttemptCredential(
                                7, LEASE.attemptId(), LEASE.leaseEpoch(), LEASE.leaseToken(), ROUTE)),
                        eq(LEASE.leasedUntil()),
                        argThat(prompt -> prompt.input().contains("How do I start?")),
                        eq(false));
        assertThat(count("ANSWERED")).isOne();
    }

    static Stream<ReviewModelCalls.Answer> unusable() {
        return Stream.of(
                new ReviewModelCalls.Answer.NoCall(),
                new ReviewModelCalls.Answer.Cut(),
                called("not json"),
                called("{}"),
                called("{\"text\": 3}"),
                called("{\"text\": \"  \"}"),
                called("{\"text\": \"ok\", \"more\": true}"),
                called("{\"text\": \"\\u0000\"}"),
                called("{\"text\": \"" + "x".repeat(PersonalQuestionHandler.MAX_ANSWER + 1) + "\"}"));
    }

    @ParameterizedTest
    @MethodSource("unusable")
    void shouldAskOnceMoreAndThenEndTheQuestionWhenNoReplyIsUsable(ReviewModelCalls.Answer reply) {
        replies(reply, reply);

        handler.run(LEASE);

        assertThat(committed()).isEqualTo(new Outcome.Failed(Refusal.ANSWER_INVALID));
        verify(calls, times(PersonalQuestionHandler.CALLS)).ask(any(), any(), any(), anyBoolean());
        assertThat(count("ANSWER_INVALID")).isOne();
    }

    @Test
    void shouldAskWithoutReasoningAfterACutAnswer() {
        replies(new ReviewModelCalls.Answer.Cut(), called("{\"text\": \"Yes\"}"));

        handler.run(LEASE);

        var order = inOrder(calls);
        order.verify(calls).ask(any(), any(), any(), eq(false));
        order.verify(calls).ask(any(), any(), any(), eq(true));
        assertThat(committed()).isEqualTo(new Outcome.Answered(new BasisRef(LEASE.attemptId()), "Yes"));
    }

    @Test
    void shouldEndTheQuestionAtAFinalRefusalAndTryAgainSoonAfterAPassingOne() {
        replies(new ReviewModelCalls.Answer.Refused("BUDGET", true));
        handler.run(LEASE);
        assertThat(committed()).isEqualTo(new Outcome.Failed(Refusal.LIMITS_CHANGED));
        assertThat(count("NOT_ANSWERED")).isOne();

        clearInvocations(attempts);
        replies(new ReviewModelCalls.Answer.Refused("CAPACITY", false));
        assertThat(handler.run(LEASE)).isEqualTo(new CommitResult.Lost());
        verify(attempts).renew(LEASE, PersonalQuestionHandler.retryAfter(LEASE.leaseEpoch()));
        verify(attempts, never()).commit(any(), any());
    }

    /** The gateway names a refused personal grant by its reason, so the person sees why, not a provider refusal. */
    @Test
    void shouldEndTheQuestionWithTheReasonOfARefusedPersonalGrant() {
        for (var reason : PersonalGrant.Reason.values()) {
            clearInvocations(attempts);
            replies(new ReviewModelCalls.Answer.Refused("PERSONAL_" + reason.name(), true));
            handler.run(LEASE);
            assertThat(committed())
                    .as(reason.name())
                    .isEqualTo(new Outcome.Failed(
                            reason == PersonalGrant.Reason.UNKNOWN_SPEND
                                    ? Refusal.LIMITS_CHANGED
                                    : Refusal.valueOf(reason.name())));
        }
    }

    @Test
    void shouldWaitLongerAfterTheSecondPassingRefusalAndKeepNobodyWaitingAfterTheLast() {
        assertThat(PersonalQuestionHandler.retryAfter(1)).isEqualTo(Duration.ofSeconds(5));
        assertThat(PersonalQuestionHandler.retryAfter(2)).isEqualTo(Duration.ofMinutes(1));
        assertThat(PersonalQuestionHandler.retryAfter(MentorAttempt.MAX_CLAIMS)).isEqualTo(Duration.ofSeconds(5));
    }

    @Test
    void shouldCommitNothingOnceTheLeaseIsLost() {
        replies(called("{\"text\": \"Late\"}"));
        when(attempts.renew(any(), any())).thenReturn(false);

        assertThat(handler.run(LEASE)).isEqualTo(new CommitResult.Lost());

        verify(attempts, never()).commit(any(), any());
    }

    @Test
    void shouldCallNoModelForAQuestionWithoutWordsOrOneThatDoesNotFit() {
        prepared(ROUTE);
        handler.run(LEASE);
        assertThat(committed()).isEqualTo(new Outcome.Failed(Refusal.NOT_ADMITTED));

        clearInvocations(attempts);
        prepared(new PersonalRoute(7, 11, 12, DataHandlingTier.CLOUD, 13, 6_100, 4_000), question("x".repeat(800)));
        handler.run(LEASE);
        assertThat(committed()).isEqualTo(new Outcome.Failed(Refusal.LIMITS_CHANGED));

        verifyNoInteractions(calls);
    }

    private void prepared(PersonalRoute route, ContextPacket.Item... items) {
        when(attempts.prepare(LEASE))
                .thenReturn(new PrepareResult.Prepared(FrozenRoute.personal(route), List.of(items)));
    }

    private void replies(ReviewModelCalls.Answer first, ReviewModelCalls.Answer... more) {
        when(calls.ask(any(), any(), any(), anyBoolean())).thenReturn(first, more);
    }

    private Outcome committed() {
        var outcome = ArgumentCaptor.forClass(Outcome.class);
        verify(attempts).commit(eq(LEASE), outcome.capture());
        return outcome.getValue();
    }

    private double count(String outcome) {
        return meters.counter(MentorMetrics.PERSONAL_QUESTION, "outcome", outcome)
                .count();
    }

    private static ReviewModelCalls.Answer called(String arguments) {
        return new ReviewModelCalls.Answer.Called(arguments, "test-model");
    }

    private static ContextPacket.Item question(String text) {
        var ref = new SourceRef("message", UUID.randomUUID().toString(), "1", new SourceScope.Account(7));
        return new ContextPacket.Item(ContextPacket.Section.INPUT, ContextPacket.Role.PERSON, ref, true, text);
    }
}
