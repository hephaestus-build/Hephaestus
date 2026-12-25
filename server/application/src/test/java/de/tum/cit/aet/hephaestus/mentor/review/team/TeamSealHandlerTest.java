package de.tum.cit.aet.hephaestus.mentor.review.team;

import static de.tum.cit.aet.hephaestus.mentor.review.team.TeamPacketFixtures.result;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import de.tum.cit.aet.hephaestus.mentor.context.ContextPacket;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamPlacePosts;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamPost;
import de.tum.cit.aet.hephaestus.mentor.metrics.MentorMetrics;
import de.tum.cit.aet.hephaestus.mentor.runtime.CommitResult;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorAttempt;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorRequest;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorTeamAttempts;
import de.tum.cit.aet.hephaestus.mentor.runtime.Outcome;
import de.tum.cit.aet.hephaestus.mentor.runtime.PrepareResult;
import de.tum.cit.aet.hephaestus.mentor.runtime.Refusal;
import de.tum.cit.aet.hephaestus.mentor.runtime.ReplyShape;
import de.tum.cit.aet.hephaestus.mentor.runtime.ReviewDecision;
import de.tum.cit.aet.hephaestus.mentor.runtime.ReviewOutcome;
import de.tum.cit.aet.hephaestus.mentor.runtime.TeamAttemptLease;
import de.tum.cit.aet.hephaestus.mentor.runtime.TeamGuidanceChange;
import de.tum.cit.aet.hephaestus.mentor.spi.FrozenRoute;
import de.tum.cit.aet.hephaestus.mentor.spi.ModelCatalog;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewModelCalls;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewScope;
import de.tum.cit.aet.hephaestus.mentor.spi.SealedReviewRef;
import de.tum.cit.aet.hephaestus.mentor.spi.TeamDecisionReads;
import de.tum.cit.aet.hephaestus.mentor.spi.TeamReviewPrompt;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.SealedReviewReads.SealedTeamResult;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.ObjectMapper;

/** One leased attempt of a team review, from prepare to its commit (RV3 § 2; V24, V25). */
@Tag("unit")
class TeamSealHandlerTest {
    private static final Instant SEALED = Instant.parse("2026-12-03T09:00:00Z");
    private static final FrozenRoute ROUTE = FrozenRoute.workspace(41L, ModelCatalog.WORKSPACE, 7, 9);
    private static final CommitResult SETTLED =
            new CommitResult.Settled(MentorAttempt.EndReason.ANSWERED, MentorRequest.State.ANSWERED);

    private final ObjectMapper mapper = new ObjectMapper();
    private final MentorTeamAttempts attempts = mock(MentorTeamAttempts.class);
    private final TeamSealRead reads = mock(TeamSealRead.class);
    private final ReviewModelCalls calls = mock(ReviewModelCalls.class);
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final TeamSealHandler handler =
            new TeamSealHandler(attempts, reads, calls, mapper, Clock.fixed(SEALED, ZoneOffset.UTC), meters);

    private final TeamAttemptLease lease = new TeamAttemptLease(
            new ReviewScope.Team(41, UUID.randomUUID()),
            UUID.randomUUID(),
            UUID.randomUUID(),
            1,
            MentorAttempt.WorkClass.BACKGROUND,
            2,
            UUID.randomUUID(),
            SEALED.plusSeconds(300));
    private final UUID review = UUID.randomUUID();
    private final SealedTeamResult route =
            result(3, ResultOutcome.NOT_MET, "The route has no fallback", UUID.randomUUID(), SEALED);

    TeamSealHandlerTest() {
        when(attempts.commit(any(), any())).thenReturn(SETTLED);
        when(attempts.renew(any(), any())).thenReturn(true);
    }

    @Test
    void shouldEndWithoutAReadWhenPrepareRefuses() {
        var refused = new PrepareResult.Refused(MentorAttempt.EndReason.NOT_ADMITTED, MentorRequest.State.FAILED);
        when(attempts.prepare(lease)).thenReturn(refused);

        assertThat(handler.run(lease))
                .isEqualTo(new CommitResult.Settled(MentorAttempt.EndReason.NOT_ADMITTED, MentorRequest.State.FAILED));

        verifyNoInteractions(reads, calls);
        verify(attempts, never()).commit(any(), any());
    }

    @Test
    void shouldCallNoModelWhenTheReadLosesItsLease() {
        prepared();
        when(reads.read(lease)).thenReturn(new TeamSealRead.Lost());

        handler.run(lease);

        verifyNoInteractions(calls);
        verify(attempts).commit(lease, new Outcome.Failed(Refusal.STALE_ATTEMPT));
    }

    /**
     * Sonnet 1: a refusal at the read ends the request with its reason and frees the lease, never as a lost lease. The
     * commit's own authority check then records the reason it finds.
     */
    @Test
    void shouldCommitTheReadsRefusalWithItsReasonAndCallNoModel() {
        prepared();
        when(reads.read(lease))
                .thenReturn(new TeamSealRead.Refused(MentorRequest.EndReason.TEAM_AI_NOT_PERMITTED))
                .thenReturn(new TeamSealRead.Refused(MentorRequest.EndReason.NOT_ADMITTED));

        handler.run(lease);
        handler.run(lease);

        verifyNoInteractions(calls);
        verify(attempts).commit(lease, new Outcome.Failed(Refusal.AUTHORIZATION_CHANGED));
        verify(attempts).commit(lease, new Outcome.Failed(Refusal.NOT_ADMITTED));
        verify(attempts, never()).commit(lease, new Outcome.Failed(Refusal.STALE_ATTEMPT));
    }

    @Test
    void shouldEndSilentlyWhenTheReviewHasNothingToPost() {
        prepared();
        when(reads.read(lease)).thenReturn(new TeamSealRead.Silent(ReviewOutcome.NOTHING_TO_SAY));

        handler.run(lease);

        verifyNoInteractions(calls);
        verify(attempts)
                .commit(
                        lease,
                        new Outcome.Reviewed(
                                new ReviewDecision(null, ReviewOutcome.NOT_RUN, null, ReviewOutcome.NOTHING_TO_SAY)));
    }

    /** Each value of both counters reads 0 from start, so a rate over it sees the first post and the first refusal. */
    @Test
    void shouldRegisterEveryCounterAtZeroWhenItStarts() {
        var outcomes = new TreeSet<String>();
        for (var counter : meters.find(MentorMetrics.TEAM_POST).counters()) {
            assertThat(counter.count()).isZero();
            outcomes.add(Objects.requireNonNull(counter.getId().getTag("outcome")));
        }
        assertThat(outcomes)
                .containsExactlyInAnyOrder(
                        "WRITTEN", "ANSWER_INVALID", "NOTHING_TO_SAY", "NOT_ENABLED", "TOO_LARGE", "OUTPUT_LIMIT");
        var reasons = new TreeSet<String>();
        for (var counter : meters.find(MentorMetrics.REVISIT_REFUSED).counters()) {
            assertThat(counter.count()).isZero();
            reasons.add(Objects.requireNonNull(counter.getId().getTag("reason")));
        }
        assertThat(reasons)
                .containsExactlyInAnyOrder(
                        "MALFORMED",
                        "NO_CITATION",
                        "UNKNOWN_CITATION",
                        "MEMBER_NAME",
                        "GRADE_WORD",
                        "MISSING",
                        "LEFT_OUT",
                        "UNEARNED_CONCLUSION");
        var replies = new TreeSet<String>();
        for (var counter : meters.find(MentorMetrics.TEAM_REPLY_REFUSED).counters()) {
            assertThat(counter.count()).isZero();
            replies.add(Objects.requireNonNull(counter.getId().getTag("reason")));
        }
        assertThat(replies)
                .containsExactlyInAnyOrder(
                        "MALFORMED", "NO_CITATION", "UNKNOWN_CITATION", "MEMBER_NAME", "GRADE_WORD", "NO_CALL");
        var guidance = new TreeSet<String>();
        for (var counter : meters.find(MentorMetrics.TEAM_GUIDANCE_INVALID).counters()) {
            assertThat(counter.count()).isZero();
            guidance.add(Objects.requireNonNull(counter.getId().getTag("reason")));
        }
        assertThat(guidance)
                .containsExactlyInAnyOrderElementsOf(Arrays.stream(TeamGuidanceChange.Invalid.Reason.values())
                        .map(Enum::name)
                        .toList());
        var choices = new TreeSet<String>();
        for (var counter : meters.find(MentorMetrics.TEAM_CHOICE_DROPPED).counters()) {
            assertThat(counter.count()).isZero();
            choices.add(Objects.requireNonNull(counter.getId().getTag("reason")));
        }
        assertThat(choices)
                .containsExactlyInAnyOrder("MALFORMED", "NO_CITATION", "UNKNOWN_CITATION", "MEMBER_NAME", "GRADE_WORD");
        assertThat(meters.get(MentorMetrics.TEAM_CHOICE_DECLINED).counter().count())
                .isZero();
        var shapes = new TreeSet<String>();
        for (var counter : meters.find(MentorMetrics.TEAM_REPLY_SHAPE).counters()) {
            assertThat(counter.count()).isZero();
            shapes.add(counter.getId().getTag("part") + ":" + counter.getId().getTag("rule"));
        }
        assertThat(shapes)
                .containsExactlyInAnyOrderElementsOf(Arrays.stream(ReplyShape.Part.values())
                        .flatMap(part ->
                                Arrays.stream(ReplyShape.Rule.values()).map(rule -> part.label() + ":" + rule.name()))
                        .toList());
    }

    /**
     * A reply whose guidance entries all fail their check is still posted, once, with no other call. Each entry is
     * left out and counted by its reason, so an operator sees which check left it out without the reply's text.
     */
    @Test
    void shouldPostTheReplyAndCountEachGuidanceEntryThatTheCheckLeftOut() {
        prepared();
        packet();
        when(calls.ask(any()))
                .thenReturn(new ReviewModelCalls.Answer.Called(
                        "{\"body\":\"The route still has no fallback.\",\"citations\":[\""
                                + route.result().id()
                                + "\"],\"choice\":null,\"revisits\":[],\"guidance\":["
                                + "{\"practice\":3,\"change\":\"RETIRE\",\"reason\":\"RESOLVED\",\"text\":\"Done.\"},"
                                + "{\"practice\":99,\"change\":\"REVISE\",\"text\":\"Plan a fallback route.\","
                                + "\"observations\":[\"" + route.result().id() + "\"],\"decisions\":[]}]}",
                        "m"));

        handler.run(lease);

        verify(calls, times(1)).ask(any());
        verify(attempts)
                .commit(
                        eq(lease),
                        argThat(outcome -> writtenPost(outcome)
                                && outcome instanceof Outcome.TeamReviewed reviewed
                                && reviewed.guidance()
                                        .equals(List.of(
                                                new TeamGuidanceChange.Invalid(
                                                        3L,
                                                        TeamGuidanceChange.Invalid.Reason.SHAPE,
                                                        new ReplyShape(
                                                                ReplyShape.Path.GUIDANCE_ENTRY,
                                                                ReplyShape.Rule.UNKNOWN_KEY)),
                                                new TeamGuidanceChange.Invalid(
                                                        99L, TeamGuidanceChange.Invalid.Reason.NOT_ASSESSED)))));
        assertThat(meters.counter(MentorMetrics.TEAM_GUIDANCE_INVALID, "reason", "SHAPE")
                        .count())
                .isOne();
        assertThat(meters.counter(MentorMetrics.TEAM_GUIDANCE_INVALID, "reason", "NOT_ASSESSED")
                        .count())
                .isOne();
        // The shape refines SHAPE; an entry of the right shape that a later check left out has none.
        assertThat(meters.counter(MentorMetrics.TEAM_REPLY_SHAPE, "part", "guidance", "rule", "UNKNOWN_KEY")
                        .count())
                .isOne();
        assertThat(meters.get(MentorMetrics.TEAM_REPLY_SHAPE).counters().stream()
                        .mapToDouble(counter -> counter.count())
                        .sum())
                .isOne();
        assertThat(meters.counter(MentorMetrics.TEAM_POST, "outcome", "WRITTEN").count())
                .isOne();
        assertNoRefusedReply();
    }

    /**
     * A reply whose choice fails its check is posted at once without the choice, with no other call. The drop is counted
     * by its reason and, for a malformed choice, by its shape. One warning names the reason and the shape, never the
     * text of the choice or a key that the model chose.
     */
    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
        MALFORMED        | choice.problem:WRONG_FORM | {"problem":"secret words","options":["secret words","Compare"],"citations":["%s"]}
        UNKNOWN_CITATION | ''                        | {"problem":"3f6b2a52-0d8e-4c1f-9b55-6a0e8a8f1c01","options":["secret words","Compare"],"citations":["%s"]}
        """)
    void shouldPostWithoutTheChoiceAndCountAndWarnWhyTheCheckDroppedIt(String reason, String shape, String choice) {
        prepared();
        packet();
        when(calls.ask(any()))
                .thenReturn(new ReviewModelCalls.Answer.Called(
                        "{\"body\":\"The route still has no fallback.\",\"citations\":[\""
                                + route.result().id()
                                + "\"],\"choice\":"
                                + choice.formatted(route.result().id()) + ",\"revisits\":[]}",
                        "m"));
        var logger = (Logger) LoggerFactory.getLogger(TeamSealHandler.class);
        var appender = new ListAppender<ILoggingEvent>();
        appender.start();
        logger.addAppender(appender);
        try {
            handler.run(lease);
        } finally {
            logger.detachAppender(appender);
        }

        verify(calls, times(1)).ask(any());
        verify(attempts)
                .commit(
                        eq(lease),
                        argThat(outcome -> writtenPost(outcome)
                                && outcome instanceof Outcome.TeamReviewed reviewed
                                && reviewed.post().content() instanceof TeamPost.Composed composed
                                && composed.choice() == null));
        assertThat(meters.counter(MentorMetrics.TEAM_CHOICE_DROPPED, "reason", reason)
                        .count())
                .isOne();
        assertThat(meters.get(MentorMetrics.TEAM_REPLY_SHAPE).counters().stream()
                        .mapToDouble(counter -> counter.count())
                        .sum())
                .isEqualTo(shape.isEmpty() ? 0.0 : 1.0);
        if (!shape.isEmpty()) {
            assertThat(meters.counter(MentorMetrics.TEAM_REPLY_SHAPE, "part", "choice", "rule", "WRONG_FORM")
                            .count())
                    .isOne();
        }
        assertThat(meters.counter(MentorMetrics.TEAM_POST, "outcome", "WRITTEN").count())
                .isOne();
        assertNoRefusedReply();
        assertThat(appender.list).singleElement().satisfies(event -> {
            assertThat(event.getLevel()).isEqualTo(Level.WARN);
            Map<String, String> fields = event.getKeyValuePairs().stream()
                    .collect(Collectors.toMap(pair -> pair.key, pair -> String.valueOf(pair.value)));
            assertThat(fields)
                    .containsEntry("event.name", "mentor.review.team_choice_dropped")
                    .containsEntry("workspace.id", "41")
                    .containsEntry("review.id", review.toString())
                    .containsEntry("mentor.attempt.id", lease.attemptId().toString())
                    .containsEntry("mentor.attempt.epoch", "2")
                    .containsEntry("mentor.reply.reasons", reason)
                    .containsEntry("mentor.reply.shapes", shape);
            assertThat(event.getFormattedMessage() + fields).doesNotContain("secret words", "Compare");
        });
    }

    /**
     * A reply that offers no choice although the packet named candidates is the model's judgment that no real choice
     * exists. The post goes out, the declined choice is counted, and nothing warns: it is no failure.
     */
    @Test
    void shouldCountAChoiceThatTheMentorDeclinedWithoutAWarning() {
        prepared();
        packet(List.of(), true);
        when(calls.ask(any())).thenReturn(valid());
        var logger = (Logger) LoggerFactory.getLogger(TeamSealHandler.class);
        var appender = new ListAppender<ILoggingEvent>();
        appender.start();
        logger.addAppender(appender);
        try {
            handler.run(lease);
        } finally {
            logger.detachAppender(appender);
        }

        verify(calls, times(1)).ask(any());
        verify(attempts).commit(eq(lease), argThat(outcome -> writtenPost(outcome)));
        assertThat(meters.get(MentorMetrics.TEAM_CHOICE_DECLINED).counter().count())
                .isOne();
        assertThat(meters.get(MentorMetrics.TEAM_CHOICE_DROPPED).counters())
                .allSatisfy(counter -> assertThat(counter.count()).isZero());
        assertThat(appender.list).noneMatch(event -> event.getLevel() == Level.WARN);
    }

    /** A choice that the reply offers and the check keeps is no declined choice. */
    @Test
    void shouldCountNoDeclinedChoiceWhenTheReplyOffersAChoiceThatTheCheckKeeps() {
        prepared();
        var candidate = packet(List.of(), true).getFirst();
        when(calls.ask(any()))
                .thenReturn(withChoice("{\"problem\":\"" + candidate.problemId()
                        + "\",\"options\":[\"Verify the route\",\"Compare another route\"],\"citations\":[\""
                        + route.result().id() + "\"]}"));

        handler.run(lease);

        verify(attempts)
                .commit(
                        eq(lease),
                        argThat(outcome -> writtenPost(outcome)
                                && outcome instanceof Outcome.TeamReviewed reviewed
                                && reviewed.post().content() instanceof TeamPost.Composed composed
                                && composed.choice() != null));
        assertThat(meters.get(MentorMetrics.TEAM_CHOICE_DECLINED).counter().count())
                .isZero();
    }

    /** A choice that the check dropped counts as dropped, never also as declined. */
    @Test
    void shouldCountNoDeclinedChoiceWhenTheCheckDroppedTheChoice() {
        prepared();
        packet(List.of(), true);
        when(calls.ask(any()))
                .thenReturn(withChoice("{\"problem\":\"not an id\",\"options\":[\"Verify\","
                        + "\"Compare\"],\"citations\":[\"" + route.result().id() + "\"]}"));

        handler.run(lease);

        assertThat(meters.counter(MentorMetrics.TEAM_CHOICE_DROPPED, "reason", "MALFORMED")
                        .count())
                .isOne();
        assertThat(meters.get(MentorMetrics.TEAM_CHOICE_DECLINED).counter().count())
                .isZero();
    }

    /** With no candidate in the packet, a reply without a choice declines nothing. */
    @Test
    void shouldCountNoDeclinedChoiceWhenThePacketNamesNoCandidate() {
        prepared();
        packet();
        when(calls.ask(any())).thenReturn(valid());

        handler.run(lease);

        verify(attempts).commit(eq(lease), argThat(outcome -> writtenPost(outcome)));
        assertThat(meters.get(MentorMetrics.TEAM_CHOICE_DECLINED).counter().count())
                .isZero();
    }

    @Test
    void shouldFailWithTheCallsRefusal() {
        prepared();
        packet();
        when(calls.ask(any())).thenReturn(new ReviewModelCalls.Answer.Refused("ROUTE_CHANGED", true));

        handler.run(lease);

        verify(attempts).commit(lease, new Outcome.Failed(Refusal.NOT_ADMITTED));
        assertNoRefusedReply();
    }

    /**
     * A final refusal ends a team's attempt as it ends a person's, never as a lost lease. A team has no person's consent
     * to change, so a refused model is not admitted.
     */
    @ParameterizedTest
    @CsvSource({
        "AI_CHOICE, NOT_ADMITTED, not_admitted",
        "TEAM_AI_NOT_PERMITTED, AUTHORIZATION_CHANGED, authorization_changed",
        "WORK_SPENT, LIMITS_CHANGED, limits_changed",
        "REVIEW_UNAVAILABLE, AUTHORIZATION_CHANGED, review_unavailable",
        "BUDGET, LIMITS_CHANGED, limits_changed",
        "STATUS_401, PROVIDER_REFUSED, provider_refused"
    })
    void shouldEndAndCountAFinalRefusalWithoutEverRecordingAConsentChange(String reason, Refusal refusal, String tag) {
        prepared();
        packet();
        when(calls.ask(any())).thenReturn(new ReviewModelCalls.Answer.Refused(reason, true));

        handler.run(lease);

        var order = inOrder(attempts);
        order.verify(attempts).renew(lease, TeamSealHandler.RENEWAL);
        order.verify(attempts).commit(lease, new Outcome.Failed(refusal));
        assertRefused(tag);
    }

    /** A lease that ended during the call cannot be renewed: nothing is committed, and its refusal is still counted. */
    @Test
    void shouldCountARefusalWhoseLeaseHasEnded() {
        prepared();
        packet();
        when(calls.ask(any())).thenReturn(new ReviewModelCalls.Answer.Refused("ATTEMPT_ENDED", true));
        when(attempts.renew(any(), any())).thenReturn(false);

        assertThat(handler.run(lease)).isEqualTo(new CommitResult.Lost());

        verify(attempts, never()).commit(any(), any());
        assertRefused("stale_attempt");
    }

    /** With no reply to post, a passing refusal neither commits nor renews, so a later claim calls again. */
    @ParameterizedTest
    @ValueSource(strings = {"CAPACITY", "RESPONSE_UNREADABLE"})
    void shouldLeaveAPassingRefusalToALaterClaim(String reason) {
        prepared();
        packet();
        when(calls.ask(any())).thenReturn(new ReviewModelCalls.Answer.Refused(reason, false));

        assertThat(handler.run(lease)).isEqualTo(new CommitResult.Lost());

        verify(calls, times(1)).ask(any());
        verify(attempts, never()).renew(any(), any());
        verify(attempts, never()).commit(any(), any());
        assertRefused("passing");
    }

    /** The gateway's refusal and an accepted reply are no refused reply. */
    private void assertNoRefusedReply() {
        assertThat(meters.get(MentorMetrics.TEAM_REPLY_REFUSED).counters())
                .allSatisfy(counter -> assertThat(counter.count()).isZero());
    }

    /** The one refused call is counted under {@code tag} and under no other value. */
    private void assertRefused(String tag) {
        assertThat(meters.get(MentorMetrics.REVIEW_CALL_REFUSED).counters())
                .filteredOn(counter -> counter.count() != 0)
                .singleElement()
                .satisfies(counter -> {
                    assertThat(counter.getId().getTag("refusal")).isEqualTo(tag);
                    assertThat(counter.count()).isOne();
                });
    }

    /** V24: a checked reply becomes the post, committed with the decision that it was written. */
    @Test
    void shouldCommitTheCheckedReplyAsThePost() {
        prepared();
        packet();
        when(calls.ask(any())).thenReturn(valid());

        handler.run(lease);

        // The team call has its own prompt, on the attempt's frozen route and lease epoch.
        verify(calls)
                .ask(argThat(call -> call.prompt() instanceof TeamReviewPrompt
                        && call.route().equals(ROUTE)
                        && call.leaseEpoch() == 2L));
        verify(attempts).commit(eq(lease), argThat(TeamSealHandlerTest::writtenPost));
        assertNoRefusedReply();
    }

    /**
     * A source of the post that stopped standing rolls the post's commit back. The handler then commits a changed
     * basis, so the team gets the fixed line and no later claim meets the same refusal; no post is counted.
     */
    @Test
    void shouldEndWithAChangedBasisWhenASourceOfThePostNoLongerStands() {
        prepared();
        packet();
        when(calls.ask(any())).thenReturn(valid());
        var withheld = new CommitResult.Settled(MentorAttempt.EndReason.BASIS_CHANGED, MentorRequest.State.FAILED);
        when(attempts.commit(eq(lease), argThat(TeamSealHandlerTest::writtenPost)))
                .thenThrow(new TeamPlacePosts.SourceNotStanding("A source stopped standing before its insert", null));
        when(attempts.commit(lease, new Outcome.Failed(Refusal.BASIS_CHANGED))).thenReturn(withheld);

        assertThat(handler.run(lease)).isEqualTo(withheld);

        var order = inOrder(attempts);
        order.verify(attempts).commit(eq(lease), argThat(TeamSealHandlerTest::writtenPost));
        order.verify(attempts).commit(lease, new Outcome.Failed(Refusal.BASIS_CHANGED));
        assertThat(meters.counter(MentorMetrics.TEAM_POST, "outcome", "WRITTEN").count())
                .isZero();
    }

    /** V25: a reply that fails its check gets one more call. */
    @Test
    void shouldCallOnceMoreAfterAReplyThatFailsItsCheck() {
        prepared();
        packet();
        when(calls.ask(any())).thenReturn(new ReviewModelCalls.Answer.Called("not a reply", "m"), valid());

        handler.run(lease);

        verify(calls, times(2)).ask(any());
        verify(calls, never()).ask(argThat(ReviewModelCalls.Call::lean));
        verify(attempts).commit(eq(lease), argThat(TeamSealHandlerTest::writtenPost));
        assertThat(meters.counter(MentorMetrics.TEAM_REPLY_REFUSED, "reason", "MALFORMED")
                        .count())
                .isEqualTo(1);
    }

    /**
     * A silent post warns once with the reason of each refused reply, in call order, and never with the reply's text.
     * Without it, an operator cannot tell why a team sees no post.
     */
    @Test
    void shouldCountAndWarnTheReasonOfEachRefusedReply() {
        prepared();
        packet();
        when(calls.ask(any()))
                .thenReturn(
                        new ReviewModelCalls.Answer.NoCall(),
                        new ReviewModelCalls.Answer.Called(
                                "{\"body\": \"secret words\", \"citations\": [], \"choice\": null, \"revisits\": []}",
                                "m"));
        var logger = (Logger) LoggerFactory.getLogger(TeamSealHandler.class);
        var appender = new ListAppender<ILoggingEvent>();
        appender.start();
        logger.addAppender(appender);
        try {
            handler.run(lease);
        } finally {
            logger.detachAppender(appender);
        }

        assertThat(meters.counter(MentorMetrics.TEAM_REPLY_REFUSED, "reason", "NO_CALL")
                        .count())
                .isEqualTo(1);
        assertThat(meters.counter(MentorMetrics.TEAM_REPLY_REFUSED, "reason", "NO_CITATION")
                        .count())
                .isEqualTo(1);
        assertThat(appender.list).singleElement().satisfies(event -> {
            assertThat(event.getLevel()).isEqualTo(Level.WARN);
            Map<String, String> fields = event.getKeyValuePairs().stream()
                    .collect(Collectors.toMap(pair -> pair.key, pair -> String.valueOf(pair.value)));
            assertThat(fields)
                    .containsEntry("event.name", "mentor.review.team_reply_refused")
                    .containsEntry("review.id", review.toString())
                    .containsEntry("mentor.reply.reasons", "NO_CALL,NO_CITATION");
            assertThat(event.getFormattedMessage() + fields).doesNotContain("secret words");
        });
    }

    /**
     * A malformed reply names the schema path and the rule it broke, in the counter and in the warning, in call order.
     * The warning never holds a key that the model chose, because the key's name is the model's text.
     */
    @Test
    void shouldCountAndWarnTheShapeOfEachMalformedReply() {
        prepared();
        packet();
        when(calls.ask(any()))
                .thenReturn(
                        new ReviewModelCalls.Answer.Called("not a reply", "m"),
                        new ReviewModelCalls.Answer.Called(
                                "{\"body\":\"The route.\",\"citations\":[\""
                                        + route.result().id()
                                        + "\"],\"choice\":null,\"revisits\":[],\"secretKey\":\"secret words\"}",
                                "m"));
        var logger = (Logger) LoggerFactory.getLogger(TeamSealHandler.class);
        var appender = new ListAppender<ILoggingEvent>();
        appender.start();
        logger.addAppender(appender);
        try {
            handler.run(lease);
        } finally {
            logger.detachAppender(appender);
        }

        assertThat(meters.counter(MentorMetrics.TEAM_REPLY_REFUSED, "reason", "MALFORMED")
                        .count())
                .isEqualTo(2);
        assertThat(meters.counter(MentorMetrics.TEAM_REPLY_SHAPE, "part", "reply", "rule", "NOT_JSON")
                        .count())
                .isOne();
        assertThat(meters.counter(MentorMetrics.TEAM_REPLY_SHAPE, "part", "reply", "rule", "UNKNOWN_KEY")
                        .count())
                .isOne();
        assertThat(appender.list).singleElement().satisfies(event -> {
            Map<String, String> fields = event.getKeyValuePairs().stream()
                    .collect(Collectors.toMap(pair -> pair.key, pair -> String.valueOf(pair.value)));
            assertThat(fields)
                    .containsEntry("mentor.reply.reasons", "MALFORMED,MALFORMED")
                    .containsEntry("mentor.reply.shapes", "reply:NOT_JSON,reply:UNKNOWN_KEY");
            assertThat(event.getFormattedMessage() + fields).doesNotContain("secretKey", "secret words");
        });
    }

    /**
     * A posted reply whose revisit is malformed leaves that revisit out. The revisit is counted by its reason and by
     * the schema path and rule that it broke.
     */
    @Test
    void shouldCountTheShapeOfARevisitThatThePostLeftOut() {
        prepared();
        var decision = dueDecision();
        packet(List.of(decision));
        when(calls.ask(any()))
                .thenReturn(new ReviewModelCalls.Answer.Called(
                        "{\"body\":\"The route still has no fallback.\",\"citations\":[\""
                                + route.result().id()
                                + "\"],\"choice\":null,\"revisits\":[{\"decision\":\"" + decision.id()
                                + "\",\"conclusion\":\"RESOLVED\",\"statement\":\"The route is documented.\","
                                + "\"citations\":[\"" + route.result().id() + "\"],\"parts\":[]}]}",
                        "m"));

        handler.run(lease);

        verify(attempts).commit(eq(lease), argThat(TeamSealHandlerTest::writtenPost));
        assertThat(meters.counter(MentorMetrics.REVISIT_REFUSED, "reason", "MALFORMED")
                        .count())
                .isOne();
        assertThat(meters.counter(MentorMetrics.TEAM_REPLY_SHAPE, "part", "revisits", "rule", "UNKNOWN_VALUE")
                        .count())
                .isOne();
        assertNoRefusedReply();
    }

    /**
     * A reasoning model can spend the whole output limit on its reasoning. The same call would be cut again, so the call
     * after a cut reply asks for the least reasoning, and its reply is posted.
     */
    @Test
    void shouldCallLeanAfterAReplyThatTheOutputLimitCut() {
        prepared();
        packet();
        when(calls.ask(any())).thenReturn(new ReviewModelCalls.Answer.Cut(), valid());

        handler.run(lease);

        var asked = ArgumentCaptor.forClass(ReviewModelCalls.Call.class);
        verify(calls, times(2)).ask(asked.capture());
        assertThat(asked.getAllValues()).extracting(ReviewModelCalls.Call::lean).containsExactly(false, true);
        verify(attempts).commit(eq(lease), argThat(TeamSealHandlerTest::writtenPost));
    }

    /**
     * A lean call that the limit cuts again leaves no reply to post. The post stays silent with its own outcome, never
     * as an invalid reply, so an admin sees that the model's limit or effort needs a change.
     */
    @Test
    void shouldStaySilentAsOutputLimitWhenTheLeanCallIsCutToo() {
        prepared();
        packet();
        when(calls.ask(any())).thenReturn(new ReviewModelCalls.Answer.Cut());
        var logger = (Logger) LoggerFactory.getLogger(TeamSealHandler.class);
        var appender = new ListAppender<ILoggingEvent>();
        appender.start();
        logger.addAppender(appender);
        try {
            handler.run(lease);
        } finally {
            logger.detachAppender(appender);
        }

        // A cut answer is no reply that the check refused, so it counts no reason and writes no refusal warning.
        assertNoRefusedReply();
        assertThat(appender.list).isEmpty();
        verify(calls, times(TeamSealHandler.CALLS)).ask(any());
        verify(attempts)
                .commit(
                        lease,
                        new Outcome.Reviewed(new ReviewDecision(
                                null, ReviewOutcome.OUTPUT_LIMIT, null, ReviewOutcome.OUTPUT_LIMIT)));
        assertThat(meters.get(MentorMetrics.TEAM_POST)
                        .tag("outcome", "OUTPUT_LIMIT")
                        .counter()
                        .count())
                .isOne();
    }

    /** V25: after the second reply fails, the post stays silent and the decision records why. */
    @Test
    void shouldStaySilentAfterTwoRepliesFailTheirCheck() {
        prepared();
        packet();
        when(calls.ask(any())).thenReturn(new ReviewModelCalls.Answer.Called("not a reply", "m"));

        handler.run(lease);

        verify(calls, times(TeamSealHandler.CALLS)).ask(any());
        verify(attempts)
                .commit(
                        lease,
                        new Outcome.Reviewed(new ReviewDecision(
                                null, ReviewOutcome.ANSWER_INVALID, null, ReviewOutcome.ANSWER_INVALID)));
    }

    /** A slow call can outlast the lease: it is renewed after each call, before the retry and before the commit. */
    @Test
    void shouldRenewTheLeaseAfterEachCall() {
        prepared();
        packet();
        when(calls.ask(any())).thenReturn(new ReviewModelCalls.Answer.Called("not a reply", "m"), valid());

        handler.run(lease);

        var order = inOrder(calls, attempts);
        order.verify(calls).ask(any());
        order.verify(attempts).renew(lease, TeamSealHandler.RENEWAL);
        order.verify(calls).ask(any());
        order.verify(attempts).renew(lease, TeamSealHandler.RENEWAL);
        order.verify(attempts).commit(eq(lease), argThat(TeamSealHandlerTest::writtenPost));
    }

    /** The lease lapsed while the model answered: no second call, and no commit for a lease the attempt lost. */
    @Test
    void shouldEndLostWhenTheLeaseLapsedDuringTheCall() {
        prepared();
        packet();
        when(calls.ask(any())).thenReturn(new ReviewModelCalls.Answer.Called("not a reply", "m"));
        when(attempts.renew(lease, TeamSealHandler.RENEWAL)).thenReturn(false);

        assertThat(handler.run(lease)).isEqualTo(new CommitResult.Lost());

        verify(calls, times(1)).ask(any());
        verify(attempts, never()).commit(any(), any());
    }

    private static boolean writtenPost(Outcome outcome) {
        return outcome instanceof Outcome.TeamReviewed reviewed
                && reviewed.decision().post() == ReviewOutcome.WRITTEN
                && reviewed.post().content() instanceof TeamPost.Composed composed
                && composed.body().startsWith("The route");
    }

    private ReviewModelCalls.Answer withChoice(String choice) {
        return new ReviewModelCalls.Answer.Called(
                "{\"body\":\"The route still has no fallback.\",\"citations\":[\""
                        + route.result().id() + "\"],\"choice\":" + choice + ",\"revisits\":[]}",
                "m");
    }

    private ReviewModelCalls.Answer valid() {
        return new ReviewModelCalls.Answer.Called(
                "{\"body\":\"The route still has no fallback.\",\"citations\":[\""
                        + route.result().id() + "\"],\"choice\":null,\"revisits\":[]}",
                "m");
    }

    private void prepared() {
        when(attempts.prepare(lease)).thenReturn(new PrepareResult.Prepared(ROUTE, List.of()));
    }

    /**
     * V53: an accepted reply that leaves a due revisit out gets one more call. When the second leaves it out too, the
     * first is posted, the revisit stays silent and its reason is counted.
     */
    @Test
    void shouldCallOnceMoreForAMissingRevisitAndCountItWhenItStaysMissing() {
        prepared();
        var decision = new TeamDecisionReads.Head(
                UUID.randomUUID(),
                UUID.randomUUID(),
                3,
                "key:route",
                UUID.randomUUID(),
                TeamDecisionReads.State.OPEN,
                "We will check the route.",
                SEALED.minusSeconds(3600));
        packet(List.of(decision));
        when(calls.ask(any())).thenReturn(valid());

        handler.run(lease);

        verify(calls, times(TeamSealHandler.CALLS)).ask(any());
        verify(attempts).commit(eq(lease), argThat(TeamSealHandlerTest::writtenPost));
        assertThat(meters.counter(MentorMetrics.REVISIT_REFUSED, "reason", "MISSING")
                        .count())
                .isEqualTo(1);
        assertThat(meters.counter(MentorMetrics.TEAM_POST, "outcome", "WRITTEN").count())
                .isEqualTo(1);
    }

    /** A commit that ends the attempt withheld settles the request, but no post and no revisit came of the reply. */
    @Test
    void shouldCountNoPostAndNoRevisitWhenTheCommitEndsWithheld() {
        prepared();
        packet(List.of(dueDecision()));
        when(calls.ask(any())).thenReturn(valid());
        var withheld = new CommitResult.Settled(MentorAttempt.EndReason.BASIS_CHANGED, MentorRequest.State.FAILED);
        when(attempts.commit(eq(lease), any())).thenReturn(withheld);

        assertThat(handler.run(lease)).isEqualTo(withheld);

        assertThat(meters.counter(MentorMetrics.REVISIT_REFUSED, "reason", "MISSING")
                        .count())
                .isZero();
        assertThat(meters.counter(MentorMetrics.TEAM_POST, "outcome", "WRITTEN").count())
                .isZero();
    }

    /**
     * V53: a second call that fails without ending the attempt (a provider error, a rate limit, a budget that open calls
     * hold, an answer too large) does not discard the accepted first reply. It is posted, and its missing revisit is counted.
     */
    @ParameterizedTest
    @ValueSource(strings = {"STATUS_502", "STATUS_429", "BUDGET_HELD", "RESPONSE_TOO_LARGE"})
    void shouldPostTheAcceptedReplyWhenTheRevisitCallFails(String reason) {
        prepared();
        packet(List.of(dueDecision()));
        when(calls.ask(any())).thenReturn(valid(), new ReviewModelCalls.Answer.Refused(reason, false));

        handler.run(lease);

        verify(calls, times(TeamSealHandler.CALLS)).ask(any());
        verify(attempts).commit(eq(lease), argThat(TeamSealHandlerTest::writtenPost));
        assertRefused("passing");
        assertThat(meters.counter(MentorMetrics.PROVIDER_UNAVAILABLE, "owner", "team")
                        .count())
                .isEqualTo(reason.startsWith("STATUS_") ? 1 : 0);
        assertThat(meters.counter(MentorMetrics.REVISIT_REFUSED, "reason", "MISSING")
                        .count())
                .isEqualTo(1);
    }

    /** A second call that ends the attempt still ends it: the first reply was answered on a route that is gone. */
    @Test
    void shouldFailWhenTheRevisitCallEndsTheAttempt() {
        prepared();
        packet(List.of(dueDecision()));
        when(calls.ask(any())).thenReturn(valid(), new ReviewModelCalls.Answer.Refused("ROUTE_CHANGED", true));

        handler.run(lease);

        verify(attempts).commit(lease, new Outcome.Failed(Refusal.NOT_ADMITTED));
    }

    /**
     * A due decision that the budget dropped was never read: the post goes without its revisit, counted as left out,
     * and no second call is made for it, since no call could write it.
     */
    @Test
    void shouldCountADueDecisionThatTheBudgetDroppedWithoutAnotherCall() {
        prepared();
        packet(List.of(dueDecision("We will check the route. " + "x".repeat(10_000))));
        when(calls.ask(any())).thenReturn(valid());

        handler.run(lease);

        verify(calls, times(1)).ask(any());
        verify(attempts).commit(eq(lease), argThat(TeamSealHandlerTest::writtenPost));
        assertThat(meters.counter(MentorMetrics.REVISIT_REFUSED, "reason", "LEFT_OUT")
                        .count())
                .isEqualTo(1);
    }

    /** Must include (12-08): a review too large for the budget ends with its own code, and the code is counted. */
    @Test
    void shouldCommitAndCountATooLargeReviewWithItsOwnCode() {
        prepared();
        when(reads.read(lease)).thenReturn(new TeamSealRead.Silent(ReviewOutcome.TOO_LARGE));

        handler.run(lease);

        verifyNoInteractions(calls);
        verify(attempts)
                .commit(
                        lease,
                        new Outcome.Reviewed(
                                new ReviewDecision(null, ReviewOutcome.NOT_RUN, null, ReviewOutcome.TOO_LARGE)));
        assertThat(meters.counter(MentorMetrics.TEAM_POST, "outcome", "TOO_LARGE")
                        .count())
                .isEqualTo(1);
    }

    private void packet() {
        packet(List.of());
    }

    /** A current decision recorded on an earlier version, so this review owes it one revisit. */
    private static TeamDecisionReads.Head dueDecision() {
        return dueDecision("We will check the route.");
    }

    private static TeamDecisionReads.Head dueDecision(String note) {
        return new TeamDecisionReads.Head(
                UUID.randomUUID(),
                UUID.randomUUID(),
                3,
                "key:route",
                UUID.randomUUID(),
                TeamDecisionReads.State.OPEN,
                note,
                SEALED.minusSeconds(3600));
    }

    /** The packet of the review, with these current decisions of the team, and no problem that leaves a choice. */
    private void packet(List<TeamDecisionReads.Head> decisions) {
        packet(decisions, false);
    }

    /**
     * The packet of the review, with these current decisions of the team. With {@code offered}, the read names the
     * review's problems that leave the team a choice as candidates, and returns them.
     */
    private List<TeamChoices.Candidate> packet(List<TeamDecisionReads.Head> decisions, boolean offered) {
        var packet = TeamSealPacket.of(
                mapper,
                new TeamSealPacket.Input(
                        41,
                        lease.team().teamId(),
                        review,
                        SEALED,
                        List.of(route),
                        null,
                        decisions,
                        Set.of(),
                        List.of(),
                        new TeamSealReply.MemberNames(Set.of(), Set.of()),
                        Map.of()));
        var assembled = ContextPacket.assemble(
                mapper, packet.items(), ContextPacket.MAX_TOKENS, ContextPacket::estimatedTokens);
        assertThat(assembled).isInstanceOf(ContextPacket.Ready.class);
        if (!(assembled instanceof ContextPacket.Ready ready)) return List.of();
        var read = packet.read(ready);
        List<TeamChoices.Candidate> candidates = offered ? TeamChoices.of(read, List.of()) : List.of();
        when(reads.read(lease))
                .thenReturn(new TeamSealRead.Packet(
                        new SealedReviewRef(41, review, UUID.randomUUID(), "a".repeat(64)),
                        read,
                        ready,
                        candidates,
                        new TeamSealReply.MemberNames(Set.of("Jo"), Set.of())));
        return candidates;
    }
}
