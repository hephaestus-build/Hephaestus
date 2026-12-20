package de.tum.cit.aet.hephaestus.mentor.review.team;

import de.tum.cit.aet.hephaestus.mentor.metrics.MentorCount;
import de.tum.cit.aet.hephaestus.mentor.metrics.MentorCounts;
import de.tum.cit.aet.hephaestus.mentor.runtime.CommitResult;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorAttempt;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorTeamAttempts;
import de.tum.cit.aet.hephaestus.mentor.runtime.Outcome;
import de.tum.cit.aet.hephaestus.mentor.runtime.PrepareResult;
import de.tum.cit.aet.hephaestus.mentor.runtime.Refusal;
import de.tum.cit.aet.hephaestus.mentor.runtime.ReviewCallRefusals;
import de.tum.cit.aet.hephaestus.mentor.runtime.TeamAttemptLease;
import de.tum.cit.aet.hephaestus.mentor.runtime.TeamQuestionWork;
import de.tum.cit.aet.hephaestus.mentor.spi.FrozenRoute;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewModelCalls;
import de.tum.cit.aet.hephaestus.mentor.spi.TeamReviewPrompt;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnAgentRuntime;
import io.micrometer.core.instrument.MeterRegistry;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import org.jspecify.annotations.Nullable;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * Answers one leased question of a team member (RV3b4): prepare, the read, the team call and the commit, each in its own
 * transaction, with none across the call. The answer goes only into the asked review's thread, which the commit writes.
 * A reply that fails its check gets one more call; after the second the question ends unanswered, and the thread shows
 * that no answer comes. Nothing is written as review feedback.
 */
@Component
@ConditionalOnAgentRuntime
public class TeamQuestionHandler implements TeamQuestionWork {
    static final String SYSTEM = resource("mentor/team-question-answer.md");

    /** The one tool the model answers with. Its arguments are the reply that {@link TeamQuestionReply} checks. */
    static final String TOOL = "answer_team_question";

    static final String TOOL_DESCRIPTION = "Answer the member's question in the team's discussion of this review.";

    static final String TOOL_PARAMETERS = resource("mentor/team-question-answer.tool.json");

    private final MentorTeamAttempts attempts;
    private final TeamQuestionRead reads;
    private final ReviewModelCalls calls;
    private final ObjectMapper mapper;
    private final Clock clock;
    private final MentorCounts counts;
    private final ReviewCallRefusals refusals;

    public TeamQuestionHandler(
            MentorTeamAttempts attempts,
            TeamQuestionRead reads,
            ReviewModelCalls calls,
            ObjectMapper mapper,
            Clock clock,
            MeterRegistry meters) {
        this.attempts = attempts;
        this.reads = reads;
        this.calls = calls;
        this.mapper = mapper;
        this.clock = clock;
        this.counts = new MentorCounts(meters);
        this.refusals = new ReviewCallRefusals(counts);
    }

    @Override
    public CommitResult run(TeamAttemptLease lease) {
        FrozenRoute route;
        switch (attempts.prepare(lease)) {
            case PrepareResult.Prepared prepared -> route = prepared.route();
            case PrepareResult.Refused refused -> {
                return new CommitResult.Settled(refused.end(), refused.request());
            }
            case PrepareResult.Lost _ -> {
                return new CommitResult.Lost();
            }
        }
        return switch (reads.read(lease)) {
            case TeamQuestionRead.Lost _ -> attempts.commit(lease, new Outcome.Failed(Refusal.STALE_ATTEMPT));
            // The commit checks the authority again and ends the request with the reason it finds then.
            case TeamQuestionRead.Refused refused ->
                attempts.commit(lease, new Outcome.Failed(TeamSealHandler.refusal(refused.reason())));
            // The question does not fit beside the review's cause: the call bound refuses it.
            case TeamQuestionRead.TooLarge _ -> attempts.commit(lease, new Outcome.Failed(Refusal.LIMITS_CHANGED));
            case TeamQuestionRead.Packet packet -> answer(lease, route, packet);
        };
    }

    /**
     * Calls the model at most {@link TeamSealHandler#CALLS} times, until a reply passes its check. A reply that the output
     * limit cut makes the next call lean, as for a team post. A final refusal of the gateway ends the attempt with its
     * refusal; a passing one leaves the lease to lapse, and a later claim calls again.
     */
    private CommitResult answer(TeamAttemptLease lease, FrozenRoute route, TeamQuestionRead.Packet packet) {
        var prompt = new TeamReviewPrompt(SYSTEM, packet.ready().payload(), TOOL, TOOL_DESCRIPTION, TOOL_PARAMETERS);
        Instant deadline = lease.leasedUntil();
        TeamQuestionReply.@Nullable Accepted accepted = null;
        boolean cut = false;
        for (int asked = 0; asked < TeamSealHandler.CALLS && accepted == null; asked++) {
            var call = new ReviewModelCalls.Call(
                    lease.attemptId(), lease.leaseEpoch(), deadline, lease.team(), route, packet.review(), prompt, cut);
            var answer = calls.ask(call);
            cut = answer instanceof ReviewModelCalls.Answer.Cut;
            if (answer instanceof ReviewModelCalls.Answer.Refused refused) {
                var ended = refusals.end(
                        call,
                        refused,
                        outcome -> attempts.renew(lease, TeamSealHandler.RENEWAL)
                                ? attempts.commit(lease, outcome)
                                : new CommitResult.Lost());
                return ended != null ? ended : new CommitResult.Lost();
            }
            if (!attempts.renew(lease, TeamSealHandler.RENEWAL)) return new CommitResult.Lost();
            deadline = clock.instant().plus(TeamSealHandler.RENEWAL);
            if (answer instanceof ReviewModelCalls.Answer.Called(String arguments, String _)
                    && TeamQuestionReply.check(mapper, arguments, packet.packet(), packet.memberNames())
                            instanceof TeamQuestionReply.Accepted checked) {
                accepted = checked;
            }
        }
        if (accepted == null) {
            var failed = attempts.commit(lease, new Outcome.Failed(Refusal.ANSWER_INVALID));
            // Counted once the commit ended the question for its replies, not when another end came first.
            if (failed instanceof CommitResult.Settled settled
                    && settled.end() == MentorAttempt.EndReason.ATTEMPTS_EXHAUSTED) {
                counts.increment(MentorCount.TEAM_QUESTION_ANSWER_INVALID);
            }
            return failed;
        }
        var post = TeamQuestionReply.post(
                lease.team(), packet.review().reviewId(), lease.requestId(), packet.packet(), accepted);
        var committed = TeamSealHandler.commitStanding(attempts, lease, new Outcome.TeamAnswered(post));
        if (committed instanceof CommitResult.Settled settled && settled.end() == MentorAttempt.EndReason.ANSWERED) {
            counts.increment(
                    accepted.cannotSay() ? MentorCount.TEAM_QUESTION_CANNOT_SAY : MentorCount.TEAM_QUESTION_ANSWERED);
        }
        return committed;
    }

    private static String resource(String path) {
        try {
            return new ClassPathResource(path).getContentAsString(StandardCharsets.UTF_8);
        } catch (IOException missing) {
            throw new UncheckedIOException(missing);
        }
    }
}
