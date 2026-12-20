package de.tum.cit.aet.hephaestus.mentor.review.team;

import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamPlacePosts;
import de.tum.cit.aet.hephaestus.mentor.metrics.MentorCount;
import de.tum.cit.aet.hephaestus.mentor.metrics.MentorCounts;
import de.tum.cit.aet.hephaestus.mentor.runtime.CommitResult;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorAttempt;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorRequest;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorTeamAttempts;
import de.tum.cit.aet.hephaestus.mentor.runtime.Outcome;
import de.tum.cit.aet.hephaestus.mentor.runtime.PrepareResult;
import de.tum.cit.aet.hephaestus.mentor.runtime.Refusal;
import de.tum.cit.aet.hephaestus.mentor.runtime.ReplyShape;
import de.tum.cit.aet.hephaestus.mentor.runtime.ReviewCallRefusals;
import de.tum.cit.aet.hephaestus.mentor.runtime.ReviewDecision;
import de.tum.cit.aet.hephaestus.mentor.runtime.ReviewOutcome;
import de.tum.cit.aet.hephaestus.mentor.runtime.TeamAttemptLease;
import de.tum.cit.aet.hephaestus.mentor.runtime.TeamGuidanceChange;
import de.tum.cit.aet.hephaestus.mentor.runtime.TeamReviewWork;
import de.tum.cit.aet.hephaestus.mentor.spi.FrozenRoute;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewModelCalls;
import de.tum.cit.aet.hephaestus.mentor.spi.SealedReviewRef;
import de.tum.cit.aet.hephaestus.mentor.spi.TeamReviewPrompt;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnAgentRuntime;
import io.micrometer.core.instrument.MeterRegistry;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * Runs one leased attempt of a sealed team review to its commit (RV3 § 2): prepare, the read, the team call and the
 * commit, each in its own transaction, with none across the call.
 */
@Component
@ConditionalOnAgentRuntime
public class TeamSealHandler implements TeamReviewWork {
    private static final Logger log = LoggerFactory.getLogger(TeamSealHandler.class);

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

    private final MentorTeamAttempts attempts;
    private final TeamSealRead reads;
    private final ReviewModelCalls calls;
    private final ObjectMapper mapper;
    private final Clock clock;

    private final MentorCounts counts;

    private final ReviewCallRefusals refusals;

    public TeamSealHandler(
            MentorTeamAttempts attempts,
            TeamSealRead reads,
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
     * that fails without ending the attempt leaves the accepted reply to post: only its revisits are left out. A reply
     * that the output limit cut makes the next call lean: a reasoning model that spent the limit on its reasoning would
     * spend it again on the same prompt. When the last call is cut too, the post stays silent as {@code OUTPUT_LIMIT}.
     * A guidance entry that the check left out, or a choice that it dropped, gets no other call: the post goes without
     * it, counted by its reason, and a dropped choice also warns. A reply that offers no choice although the packet named
     * candidates is counted as declined, without a warning. Each malformed reply, choice, revisit and guidance
     * entry is also counted by its {@link ReplyShape}.
     */
    private CommitResult post(TeamAttemptLease lease, FrozenRoute route, TeamSealRead.Packet packet) {
        var prompt = new TeamReviewPrompt(SYSTEM, packet.ready().payload(), TOOL, TOOL_DESCRIPTION, TOOL_PARAMETERS);
        Instant deadline = lease.leasedUntil();
        TeamSealReply.@Nullable Accepted best = null;
        boolean cut = false;
        // Why each reply was refused, in call order. A reply without the tool call has no reason: it is null here.
        List<TeamSealReply.@Nullable Reason> refusedReplies = new ArrayList<>();
        // Where and how each malformed reply broke the tool's shape, in call order.
        List<ReplyShape> shapes = new ArrayList<>();
        ReviewModelCalls.@Nullable Call last = null;
        for (int asked = 0; asked < CALLS; asked++) {
            var call = new ReviewModelCalls.Call(
                    lease.attemptId(), lease.leaseEpoch(), deadline, lease.team(), route, packet.review(), prompt, cut);
            last = call;
            var answer = calls.ask(call);
            cut = answer instanceof ReviewModelCalls.Answer.Cut;
            if (answer instanceof ReviewModelCalls.Answer.Refused refused) {
                // The commit can wait past the lease for a member's row, so a final refusal renews it first.
                // The refusal is counted before that, because a lease that already ended cannot be renewed.
                var ended = refusals.end(
                        call,
                        refused,
                        outcome -> attempts.renew(lease, RENEWAL)
                                ? attempts.commit(lease, outcome)
                                : new CommitResult.Lost());
                if (ended != null) return ended;
                // Without a reply to post, a later claim calls again, as it does for a person's review.
                if (best == null || !attempts.renew(lease, RENEWAL)) return new CommitResult.Lost();
                break;
            }
            if (!attempts.renew(lease, RENEWAL)) return new CommitResult.Lost();
            deadline = clock.instant().plus(RENEWAL);
            var checked = answer instanceof ReviewModelCalls.Answer.Called(String arguments, String _)
                    ? TeamSealReply.check(mapper, arguments, packet.packet(), packet.candidates(), packet.memberNames())
                    : null;
            if (checked instanceof TeamSealReply.Accepted accepted) {
                if (best == null || missed(accepted) < missed(best)) best = accepted;
            } else if (!cut) {
                // A cut answer is no reply that the check refused: the output limit stopped it (OUTPUT_LIMIT).
                var refused = checked instanceof TeamSealReply.Refused each ? each : null;
                var reason = refused == null ? null : refused.reason();
                refusedReplies.add(reason);
                counts.increment(refusedReply(reason));
                var shape = refused == null ? null : refused.shape();
                if (shape != null) {
                    shapes.add(shape);
                    counts.replyShape(shape);
                }
            }
            if (best != null && missed(best) == 0) break;
        }
        if (best == null) {
            var silent = cut ? ReviewOutcome.OUTPUT_LIMIT : ReviewOutcome.ANSWER_INVALID;
            var committed = counted(
                    silent,
                    attempts.commit(lease, new Outcome.Reviewed(new ReviewDecision(null, silent, null, silent))));
            if (silent == ReviewOutcome.ANSWER_INVALID && last != null && answered(committed)) {
                refusedAll(last, refusedReplies, shapes);
            }
            return committed;
        }
        var post = TeamSealPost.of(lease.team(), packet.review().reviewId(), lease.requestId(), packet.packet(), best);
        var committed = counted(
                ReviewOutcome.WRITTEN,
                commitStanding(
                        attempts,
                        lease,
                        new Outcome.TeamReviewed(decision(ReviewOutcome.WRITTEN), post, best.guidance())));
        if (answered(committed)) {
            var dropped = best.droppedChoice();
            if (dropped != null) {
                counts.increment(droppedChoice(dropped.reason()));
                var shape = dropped.shape();
                if (shape != null) counts.replyShape(shape);
                warnChoiceDropped(lease, packet.review(), dropped);
            } else if (best.choice() == null && !packet.candidates().isEmpty()) {
                // The model judged that no candidate leaves a real choice. That is its call, not a failure: no warning.
                counts.increment(MentorCount.TEAM_CHOICE_DECLINED);
            }
            for (var refused : best.refusedRevisits()) {
                counts.increment(refusedRevisit(refused.reason()));
                var shape = refused.shape();
                if (shape != null) counts.replyShape(shape);
            }
            for (var change : best.guidance()) {
                if (change instanceof TeamGuidanceChange.Invalid invalid) {
                    counts.increment(invalidGuidance(invalid.reason()));
                    var shape = invalid.shape();
                    if (shape != null) counts.replyShape(shape);
                }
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
            counts.increment(post(outcome));
        }
        return committed;
    }

    /** The series of a post that its commit answered with {@code outcome}. */
    private static MentorCount post(ReviewOutcome outcome) {
        return switch (outcome) {
            case WRITTEN -> MentorCount.TEAM_POST_WRITTEN;
            case ANSWER_INVALID -> MentorCount.TEAM_POST_ANSWER_INVALID;
            case NOTHING_TO_SAY -> MentorCount.TEAM_POST_NOTHING_TO_SAY;
            case NOT_ENABLED -> MentorCount.TEAM_POST_NOT_ENABLED;
            case TOO_LARGE -> MentorCount.TEAM_POST_TOO_LARGE;
            case OUTPUT_LIMIT -> MentorCount.TEAM_POST_OUTPUT_LIMIT;
            default -> throw new IllegalArgumentException("A team post has no outcome " + outcome.name());
        };
    }

    /**
     * Says why the committed post stays silent: the reason of each refused reply, and the schema path and rule of each
     * malformed one. Never the text of a reply, which no row keeps, nor a key that the model chose. A team that waits
     * for its post then sees only that the mentor is not mentoring this review.
     */
    private static void refusedAll(
            ReviewModelCalls.Call call, List<TeamSealReply.@Nullable Reason> reasons, List<ReplyShape> shapes) {
        log.atWarn()
                .addKeyValue("event.name", "mentor.review.team_reply_refused")
                .addKeyValue("workspace.id", call.review().workspaceId())
                .addKeyValue("review.id", call.review().reviewId())
                .addKeyValue("mentor.attempt.id", call.attemptId())
                .addKeyValue("mentor.attempt.epoch", call.leaseEpoch())
                .addKeyValue(
                        "mentor.reply.reasons",
                        String.join(
                                ",", reasons.stream().map(TeamSealHandler::name).toList()))
                .addKeyValue(
                        "mentor.reply.shapes",
                        String.join(",", shapes.stream().map(ReplyShape::code).toList()))
                .log("The check refused every reply of the team mentor, so its post stays silent");
    }

    /**
     * Says why the posted reply went out without its choice: the reason, and the schema path and rule of a malformed
     * choice. Never the text of the choice or a key that the model chose.
     */
    private static void warnChoiceDropped(
            TeamAttemptLease lease, SealedReviewRef review, TeamSealLoop.ChoiceDropped dropped) {
        var shape = dropped.shape();
        log.atWarn()
                .addKeyValue("event.name", "mentor.review.team_choice_dropped")
                .addKeyValue("workspace.id", review.workspaceId())
                .addKeyValue("review.id", review.reviewId())
                .addKeyValue("mentor.attempt.id", lease.attemptId())
                .addKeyValue("mentor.attempt.epoch", lease.leaseEpoch())
                .addKeyValue("mentor.reply.reasons", dropped.reason().name())
                .addKeyValue("mentor.reply.shapes", shape == null ? "" : shape.code())
                .log("The check dropped the choice of the team mentor's reply, so its post goes out without it");
    }

    private static String name(TeamSealReply.@Nullable Reason reason) {
        return reason == null ? "NO_CALL" : reason.name();
    }

    /** The series of a reply that the check refused, or of one that did not call the tool ({@code null}). */
    private static MentorCount refusedReply(TeamSealReply.@Nullable Reason reason) {
        if (reason == null) return MentorCount.TEAM_REPLY_REFUSED_NO_CALL;
        return switch (reason) {
            case MALFORMED -> MentorCount.TEAM_REPLY_REFUSED_MALFORMED;
            case NO_CITATION -> MentorCount.TEAM_REPLY_REFUSED_NO_CITATION;
            case UNKNOWN_CITATION -> MentorCount.TEAM_REPLY_REFUSED_UNKNOWN_CITATION;
            case MEMBER_NAME -> MentorCount.TEAM_REPLY_REFUSED_MEMBER_NAME;
            case GRADE_WORD -> MentorCount.TEAM_REPLY_REFUSED_GRADE_WORD;
            case MISSING, LEFT_OUT, UNEARNED_CONCLUSION ->
                throw new IllegalArgumentException("The check refuses no whole reply for " + reason.name());
        };
    }

    private static MentorCount refusedRevisit(TeamSealReply.Reason reason) {
        return switch (reason) {
            case MALFORMED -> MentorCount.REVISIT_REFUSED_MALFORMED;
            case NO_CITATION -> MentorCount.REVISIT_REFUSED_NO_CITATION;
            case UNKNOWN_CITATION -> MentorCount.REVISIT_REFUSED_UNKNOWN_CITATION;
            case MEMBER_NAME -> MentorCount.REVISIT_REFUSED_MEMBER_NAME;
            case GRADE_WORD -> MentorCount.REVISIT_REFUSED_GRADE_WORD;
            case MISSING -> MentorCount.REVISIT_REFUSED_MISSING;
            case LEFT_OUT -> MentorCount.REVISIT_REFUSED_LEFT_OUT;
            case UNEARNED_CONCLUSION -> MentorCount.REVISIT_REFUSED_UNEARNED_CONCLUSION;
        };
    }

    private static MentorCount droppedChoice(TeamSealReply.Reason reason) {
        return switch (reason) {
            case MALFORMED -> MentorCount.TEAM_CHOICE_DROPPED_MALFORMED;
            case NO_CITATION -> MentorCount.TEAM_CHOICE_DROPPED_NO_CITATION;
            case UNKNOWN_CITATION -> MentorCount.TEAM_CHOICE_DROPPED_UNKNOWN_CITATION;
            case MEMBER_NAME -> MentorCount.TEAM_CHOICE_DROPPED_MEMBER_NAME;
            case GRADE_WORD -> MentorCount.TEAM_CHOICE_DROPPED_GRADE_WORD;
            case MISSING, LEFT_OUT, UNEARNED_CONCLUSION ->
                throw new IllegalArgumentException("The check drops no choice for " + reason.name());
        };
    }

    private static MentorCount invalidGuidance(TeamGuidanceChange.Invalid.Reason reason) {
        return switch (reason) {
            case SHAPE -> MentorCount.TEAM_GUIDANCE_INVALID_SHAPE;
            case UNKNOWN_VALUE -> MentorCount.TEAM_GUIDANCE_INVALID_UNKNOWN_VALUE;
            case NOT_ASSESSED -> MentorCount.TEAM_GUIDANCE_INVALID_NOT_ASSESSED;
            case DUPLICATE -> MentorCount.TEAM_GUIDANCE_INVALID_DUPLICATE;
            case TEXT -> MentorCount.TEAM_GUIDANCE_INVALID_TEXT;
            case SOURCES -> MentorCount.TEAM_GUIDANCE_INVALID_SOURCES;
            case UNEARNED -> MentorCount.TEAM_GUIDANCE_INVALID_UNEARNED;
            case NOTHING_TO_RETIRE -> MentorCount.TEAM_GUIDANCE_INVALID_NOTHING_TO_RETIRE;
        };
    }

    private static boolean answered(CommitResult committed) {
        return committed instanceof CommitResult.Settled settled && settled.end() == MentorAttempt.EndReason.ANSWERED;
    }

    /**
     * Commits a post. A source of it that stopped standing after the commit's basis check rolls that commit back, the
     * guidance that it wrote included. The attempt then ends with a changed basis, so a review's team gets the fixed
     * line, and no later claim meets the same refusal.
     */
    static CommitResult commitStanding(MentorTeamAttempts attempts, TeamAttemptLease lease, Outcome outcome) {
        try {
            return attempts.commit(lease, outcome);
        } catch (TeamPlacePosts.SourceNotStanding gone) {
            log.atInfo()
                    .addKeyValue("event.name", "mentor.review.team_source_gone")
                    .addKeyValue("workspace.id", lease.team().workspaceId())
                    .addKeyValue("mentor.attempt.id", lease.attemptId())
                    .addKeyValue("mentor.attempt.epoch", lease.leaseEpoch())
                    .log("A source of the team's post stopped standing before its commit; the attempt ends");
            return attempts.commit(lease, new Outcome.Failed(Refusal.BASIS_CHANGED));
        }
    }

    /** The runner's refusal for a reason that the read's authority check found. */
    static Refusal refusal(MentorRequest.EndReason reason) {
        return switch (reason) {
            case NOT_ADMITTED -> Refusal.NOT_ADMITTED;
            case CONSENT_CHANGED -> Refusal.CONSENT_CHANGED;
            default -> Refusal.AUTHORIZATION_CHANGED;
        };
    }

    /**
     * A team review records its advice and its post; it has no work comment and no contact. The advice is {@code
     * NOT_RUN} here: a silent read made no model call, and the commit of a written post replaces it with what became of
     * the reply's guidance changes. Calls whose replies all failed their check record {@code ANSWER_INVALID} for both,
     * since no guidance change could be read, or {@code OUTPUT_LIMIT} when the output limit cut the last one.
     */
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
