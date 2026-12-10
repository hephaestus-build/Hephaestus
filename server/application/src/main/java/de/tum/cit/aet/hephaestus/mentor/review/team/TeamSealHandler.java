package de.tum.cit.aet.hephaestus.mentor.review.team;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnAgentRuntime;
import de.tum.cit.aet.hephaestus.mentor.metrics.MentorMetrics;
import de.tum.cit.aet.hephaestus.mentor.runtime.CommitResult;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorAttempt;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorRequest;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorTeamAttempts;
import de.tum.cit.aet.hephaestus.mentor.runtime.Outcome;
import de.tum.cit.aet.hephaestus.mentor.runtime.PrepareResult;
import de.tum.cit.aet.hephaestus.mentor.runtime.Refusal;
import de.tum.cit.aet.hephaestus.mentor.runtime.ReviewDecision;
import de.tum.cit.aet.hephaestus.mentor.runtime.ReviewOutcome;
import de.tum.cit.aet.hephaestus.mentor.runtime.TeamAttemptLease;
import de.tum.cit.aet.hephaestus.mentor.runtime.TeamReviewWork;
import de.tum.cit.aet.hephaestus.mentor.spi.FrozenRoute;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewModelCalls;
import de.tum.cit.aet.hephaestus.mentor.spi.TeamReviewPrompt;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PostConstruct;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * Runs one leased attempt of a sealed team review to its commit (RV3 § 2): prepare, the read, the team call and the
 * commit, each in its own transaction, with none across the call.
 */
@Component
@ConditionalOnAgentRuntime
@RequiredArgsConstructor
public class TeamSealHandler implements TeamReviewWork {
    /** A reply that fails its check gets one more call; after the second the post stays silent (V25). */
    static final int CALLS = 2;

    /**
     * How far each renewal extends the lease: one more call and the commit. A call can outlast the runner's lease, and
     * a good answer must not end in a lost commit.
     */
    static final Duration RENEWAL = Duration.ofMinutes(10);

    static final String SYSTEM = resource("mentor/team-seal-post.md");

    /** The one tool the model answers with. Its arguments are the reply that {@link TeamSealReply} checks. */
    static final String TOOL = "post_team_feedback";

    static final String TOOL_DESCRIPTION = "Post the mentor's one message for the team's discussion of this review.";

    static final String TOOL_PARAMETERS = resource("mentor/team-seal-post.tool.json");

    /** What can become of a post that its commit settles: the read's silences, and the call's two ends. */
    private static final List<ReviewOutcome> POSTS = List.of(
            ReviewOutcome.WRITTEN,
            ReviewOutcome.ANSWER_INVALID,
            ReviewOutcome.NOTHING_TO_SAY,
            ReviewOutcome.NOT_ENABLED,
            ReviewOutcome.TOO_LARGE);

    private final MentorTeamAttempts attempts;
    private final TeamSealRead reads;
    private final ReviewModelCalls calls;
    private final ObjectMapper mapper;
    private final Clock clock;
    private final MeterRegistry meters;

    /** Each value of both counters reads 0 from start, so a rate over it sees the first post and the first refusal. */
    @PostConstruct
    void registerCounters() {
        for (var outcome : POSTS) {
            var _ = meters.counter(MentorMetrics.TEAM_POST, "outcome", outcome.name());
        }
        for (var reason : TeamSealReply.Reason.values()) {
            var _ = meters.counter(MentorMetrics.REVISIT_REFUSED, "reason", reason.name());
        }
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
            case TeamSealRead.Lost _ -> attempts.commit(lease, new Outcome.Failed(Refusal.STALE_ATTEMPT));
            // The commit checks the authority again and ends the request with the reason it finds then; this refusal
            // stands when the authority came back in between, so the request never ends as a lost lease.
            case TeamSealRead.Refused refused -> attempts.commit(lease, new Outcome.Failed(refusal(refused.reason())));
            case TeamSealRead.Silent silent ->
                counted(silent.post(), attempts.commit(lease, new Outcome.Reviewed(decision(silent.post()))));
            case TeamSealRead.Packet packet -> post(lease, route, packet);
        };
    }

    /**
     * Calls the model at most {@link #CALLS} times. A reply that fails its check, or no reply, gets one more call
     * (V25). So does an accepted reply whose due revisits were missing or failed their own check (V53): the reply with
     * fewer refused revisits is posted, and a revisit refused in it stays silent, counted by its reason. A second call
     * that fails without ending the attempt leaves the accepted reply to post: only its revisits are left out.
     */
    private CommitResult post(TeamAttemptLease lease, FrozenRoute route, TeamSealRead.Packet packet) {
        var prompt = new TeamReviewPrompt(SYSTEM, packet.ready().payload(), TOOL, TOOL_DESCRIPTION, TOOL_PARAMETERS);
        Instant deadline = lease.leasedUntil();
        TeamSealReply.@Nullable Accepted best = null;
        asking:
        for (int call = 0; call < CALLS; call++) {
            var answer = calls.ask(new ReviewModelCalls.Call(
                    lease.attemptId(), lease.leaseEpoch(), deadline, lease.team(), route, packet.review(), prompt));
            if (!attempts.renew(lease, RENEWAL)) return new CommitResult.Lost();
            deadline = clock.instant().plus(RENEWAL);
            switch (answer) {
                case ReviewModelCalls.Answer.Refused(String reason, boolean ended) -> {
                    if (!ended && best != null) break asking;
                    // A refusal that did not end the attempt leaves it to a later claim, as the personal runner does.
                    @Nullable Refusal refusal = ended ? callRefusal(reason) : null;
                    return refusal == null
                            ? new CommitResult.Lost()
                            : attempts.commit(lease, new Outcome.Failed(refusal));
                }
                case ReviewModelCalls.Answer.NoCall _ -> {}
                case ReviewModelCalls.Answer.Called(String arguments, String model) -> {
                    if (TeamSealReply.check(
                                    mapper, arguments, packet.packet(), packet.candidates(), packet.memberNames())
                            instanceof TeamSealReply.Accepted accepted) {
                        if (best == null || missed(accepted) < missed(best)) best = accepted;
                    }
                }
            }
            if (best != null && missed(best) == 0) break;
        }
        if (best == null) {
            return counted(
                    ReviewOutcome.ANSWER_INVALID,
                    attempts.commit(lease, new Outcome.Reviewed(decision(ReviewOutcome.ANSWER_INVALID))));
        }
        var post = TeamSealPost.of(lease.team(), packet.review().reviewId(), lease.requestId(), packet.packet(), best);
        var committed = counted(
                ReviewOutcome.WRITTEN,
                attempts.commit(lease, new Outcome.TeamReviewed(decision(ReviewOutcome.WRITTEN), post)));
        if (answered(committed)) {
            for (var refused : best.refusedRevisits()) {
                meters.counter(
                                MentorMetrics.REVISIT_REFUSED,
                                "reason",
                                refused.reason().name())
                        .increment();
            }
        }
        return committed;
    }

    /** The due revisits that another call could still write: one the budget left out stays out on every call. */
    private static long missed(TeamSealReply.Accepted reply) {
        return reply.refusedRevisits().stream()
                .filter(refused -> refused.reason() != TeamSealReply.Reason.LEFT_OUT)
                .count();
    }

    /**
     * Counts what became of the post once the commit answered the request. A lost lease counts nothing, and neither does
     * a commit that ended withheld, because the team then gets the fixed line and no post.
     */
    private CommitResult counted(ReviewOutcome outcome, CommitResult committed) {
        if (answered(committed)) {
            meters.counter(MentorMetrics.TEAM_POST, "outcome", outcome.name()).increment();
        }
        return committed;
    }

    private static boolean answered(CommitResult committed) {
        return committed instanceof CommitResult.Settled settled && settled.end() == MentorAttempt.EndReason.ANSWERED;
    }

    /**
     * {@link Refusal#ofCall}, but for the proxy's {@code AI_CHOICE}: it refuses a team's call for the model that the call
     * names, and no person's consent decides team work.
     */
    private static Refusal callRefusal(String rule) {
        return rule.equals("AI_CHOICE") ? Refusal.NOT_ADMITTED : Refusal.ofCall(rule);
    }

    /** The runner's refusal for a reason that the read's authority check found. */
    static Refusal refusal(MentorRequest.EndReason reason) {
        return switch (reason) {
            case NOT_ADMITTED -> Refusal.NOT_ADMITTED;
            case CONSENT_CHANGED -> Refusal.CONSENT_CHANGED;
            default -> Refusal.AUTHORIZATION_CHANGED;
        };
    }

    /** A team review records its advice and its post; it has no work comment and no contact. */
    private static ReviewDecision decision(ReviewOutcome post) {
        return new ReviewDecision(null, ReviewOutcome.NOT_RUN, null, post);
    }

    private static String resource(String path) {
        try {
            return new ClassPathResource(path).getContentAsString(StandardCharsets.UTF_8);
        } catch (IOException missing) {
            throw new UncheckedIOException(missing);
        }
    }
}
