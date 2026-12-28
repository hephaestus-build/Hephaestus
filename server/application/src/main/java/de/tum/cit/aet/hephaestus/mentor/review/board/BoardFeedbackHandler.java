package de.tum.cit.aet.hephaestus.mentor.review.board;

import de.tum.cit.aet.hephaestus.mentor.board.BoardFeedbackStore;
import de.tum.cit.aet.hephaestus.mentor.metrics.MentorCount;
import de.tum.cit.aet.hephaestus.mentor.metrics.MentorCounts;
import de.tum.cit.aet.hephaestus.mentor.runtime.BoardAttemptLease;
import de.tum.cit.aet.hephaestus.mentor.runtime.BoardReviewWork;
import de.tum.cit.aet.hephaestus.mentor.runtime.CommitResult;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorAttempt;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorBoardAttempts;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorRequest;
import de.tum.cit.aet.hephaestus.mentor.runtime.Outcome;
import de.tum.cit.aet.hephaestus.mentor.runtime.PrepareResult;
import de.tum.cit.aet.hephaestus.mentor.runtime.Refusal;
import de.tum.cit.aet.hephaestus.mentor.runtime.ReplyShape;
import de.tum.cit.aet.hephaestus.mentor.runtime.ReviewCallRefusals;
import de.tum.cit.aet.hephaestus.mentor.runtime.ReviewDecision;
import de.tum.cit.aet.hephaestus.mentor.runtime.ReviewOutcome;
import de.tum.cit.aet.hephaestus.mentor.spi.BoardReviewPrompt;
import de.tum.cit.aet.hephaestus.mentor.spi.FrozenRoute;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewModelCalls;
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
 * Runs one leased attempt of a sealed board review to its commit (RV3 § 2): prepare, the read, the board call and the
 * commit, each in its own transaction, with none across the call.
 */
@Component
@ConditionalOnAgentRuntime
public class BoardFeedbackHandler implements BoardReviewWork {
    private static final Logger log = LoggerFactory.getLogger(BoardFeedbackHandler.class);

    /** A reply that fails its check gets one more call; after the second the post stays silent (V25). */
    static final int CALLS = 2;

    /**
     * How far each renewal extends the lease: one more call and the commit. A call can outlast the runner's lease, and
     * a good answer must not end in a lost commit.
     */
    static final Duration RENEWAL = Duration.ofMinutes(10);

    static final String SYSTEM = resource("mentor/board-feedback.md");

    /** The one tool the model answers with. Its arguments are the reply that {@link BoardFeedbackReply} checks. */
    static final String TOOL = "give_feedback";

    static final String TOOL_DESCRIPTION = "Give the feedback for this board review.";

    static final String TOOL_PARAMETERS = resource("mentor/board-feedback.tool.json");

    private final MentorBoardAttempts attempts;
    private final BoardFeedbackRead reads;
    private final ReviewModelCalls calls;
    private final ObjectMapper mapper;
    private final Clock clock;

    private final MentorCounts counts;

    private final ReviewCallRefusals refusals;

    public BoardFeedbackHandler(
            MentorBoardAttempts attempts,
            BoardFeedbackRead reads,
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
    public CommitResult run(BoardAttemptLease lease) {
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
            case BoardFeedbackRead.Lost _ -> attempts.commit(lease, new Outcome.Failed(Refusal.STALE_ATTEMPT));
            // The commit checks the authority again and ends the request with the reason it finds then; this refusal
            // stands when the authority came back in between, so the request never ends as a lost lease.
            case BoardFeedbackRead.Refused refused ->
                attempts.commit(lease, new Outcome.Failed(refusal(refused.reason())));
            case BoardFeedbackRead.Silent silent ->
                counted(silent.post(), attempts.commit(lease, new Outcome.Reviewed(decision(silent.post()))));
            case BoardFeedbackRead.Packet packet -> post(lease, route, packet);
        };
    }

    /**
     * Calls the model at most {@link #CALLS} times. A reply that fails its check, or no reply, gets one more call
     * (V25). A reply
     * that the output limit cut makes the next call lean: a reasoning model that spent the limit on its reasoning would
     * spend it again on the same prompt. When the last call is cut too, the post stays silent as {@code OUTPUT_LIMIT}.
     */
    private CommitResult post(BoardAttemptLease lease, FrozenRoute route, BoardFeedbackRead.Packet packet) {
        var prompt = new BoardReviewPrompt(SYSTEM, packet.ready().payload(), TOOL, TOOL_DESCRIPTION, TOOL_PARAMETERS);
        Instant deadline = lease.leasedUntil();
        BoardFeedbackReply.@Nullable Accepted best = null;
        boolean cut = false;
        // Why each reply was refused, in call order. A reply without the tool call has no reason: it is null here.
        List<BoardFeedbackReply.@Nullable Reason> refusedReplies = new ArrayList<>();
        // Where and how each malformed reply broke the tool's shape, in call order.
        List<ReplyShape> shapes = new ArrayList<>();
        ReviewModelCalls.@Nullable Call last = null;
        for (int asked = 0; asked < CALLS; asked++) {
            var call = new ReviewModelCalls.Call(
                    lease.attemptId(),
                    lease.leaseEpoch(),
                    deadline,
                    lease.board(),
                    route,
                    packet.review(),
                    prompt,
                    cut);
            last = call;
            var answer = calls.ask(call);
            cut = answer instanceof ReviewModelCalls.Answer.Cut;
            if (answer instanceof ReviewModelCalls.Answer.Refused refused) {
                // The commit can wait past the lease for the board's row, so a final refusal renews it first.
                // The refusal is counted before that, because a lease that already ended cannot be renewed.
                var ended = refusals.end(
                        call,
                        refused,
                        outcome -> attempts.renew(lease, RENEWAL)
                                ? attempts.commit(lease, outcome)
                                : new CommitResult.Lost());
                if (ended != null) return ended;
                // Without a reply to post, a later claim calls again, as it does for a person's review.
                return new CommitResult.Lost();
            }
            if (!attempts.renew(lease, RENEWAL)) return new CommitResult.Lost();
            deadline = clock.instant().plus(RENEWAL);
            var checked = answer instanceof ReviewModelCalls.Answer.Called(String arguments, String _)
                    ? BoardFeedbackReply.check(mapper, arguments, packet.packet())
                    : null;
            if (checked instanceof BoardFeedbackReply.Accepted accepted) {
                best = accepted;
                break;
            } else if (!cut) {
                // A cut answer is no reply that the check refused: the output limit stopped it (OUTPUT_LIMIT).
                var refused = checked instanceof BoardFeedbackReply.Refused each ? each : null;
                var reason = refused == null ? null : refused.reason();
                refusedReplies.add(reason);
                counts.increment(refusedReply(reason));
                var shape = refused == null ? null : refused.shape();
                if (shape != null) {
                    shapes.add(shape);
                    counts.replyShape(shape);
                }
            }
        }
        if (best == null) {
            var silent = cut ? ReviewOutcome.OUTPUT_LIMIT : ReviewOutcome.ANSWER_INVALID;
            var committed = counted(silent, attempts.commit(lease, new Outcome.Reviewed(decision(silent))));
            if (silent == ReviewOutcome.ANSWER_INVALID && last != null && answered(committed)) {
                refusedAll(last, refusedReplies, shapes);
            }
            return committed;
        }
        var post = BoardFeedbackDraft.of(
                lease.board(), packet.review().reviewId(), lease.requestId(), packet.packet(), best);
        return counted(
                ReviewOutcome.WRITTEN,
                commitStanding(attempts, lease, new Outcome.BoardReviewed(decision(ReviewOutcome.WRITTEN), post)));
    }

    /**
     * Counts what became of the post once the commit answered the request. A lost lease counts nothing, and neither does
     * a commit that ended withheld, because the board then gets none.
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
            case WRITTEN -> MentorCount.BOARD_POST_WRITTEN;
            case ANSWER_INVALID -> MentorCount.BOARD_POST_ANSWER_INVALID;
            case NOTHING_TO_SAY -> MentorCount.BOARD_POST_NOTHING_TO_SAY;
            case NOT_ENABLED -> MentorCount.BOARD_POST_NOT_ENABLED;
            case TOO_LARGE -> MentorCount.BOARD_POST_TOO_LARGE;
            case OUTPUT_LIMIT -> MentorCount.BOARD_POST_OUTPUT_LIMIT;
            default -> throw new IllegalArgumentException("A board post has no outcome " + outcome.name());
        };
    }

    /**
     * Says why the committed post stays silent: the reason of each refused reply, and the schema path and rule of each
     * malformed one. Never the text of a reply, which no row keeps, nor a key that the model chose. The board then
     * shows only the results of the review.
     */
    private static void refusedAll(
            ReviewModelCalls.Call call, List<BoardFeedbackReply.@Nullable Reason> reasons, List<ReplyShape> shapes) {
        log.atWarn()
                .addKeyValue("event.name", "mentor.review.board_reply_refused")
                .addKeyValue("workspace.id", call.review().workspaceId())
                .addKeyValue("review.id", call.review().reviewId())
                .addKeyValue("mentor.attempt.id", call.attemptId())
                .addKeyValue("mentor.attempt.epoch", call.leaseEpoch())
                .addKeyValue(
                        "mentor.reply.reasons",
                        String.join(
                                ",",
                                reasons.stream().map(BoardFeedbackHandler::name).toList()))
                .addKeyValue(
                        "mentor.reply.shapes",
                        String.join(",", shapes.stream().map(ReplyShape::code).toList()))
                .log("The check refused every reply of the board mentor, so its post stays silent");
    }

    private static String name(BoardFeedbackReply.@Nullable Reason reason) {
        return reason == null ? "NO_CALL" : reason.name();
    }

    /** The series of a reply that the check refused, or of one that did not call the tool ({@code null}). */
    private static MentorCount refusedReply(BoardFeedbackReply.@Nullable Reason reason) {
        if (reason == null) return MentorCount.BOARD_REPLY_REFUSED_NO_CALL;
        return switch (reason) {
            case MALFORMED -> MentorCount.BOARD_REPLY_REFUSED_MALFORMED;
            case NO_CITATION -> MentorCount.BOARD_REPLY_REFUSED_NO_CITATION;
            case UNKNOWN_CITATION -> MentorCount.BOARD_REPLY_REFUSED_UNKNOWN_CITATION;
            case GRADE_WORD -> MentorCount.BOARD_REPLY_REFUSED_GRADE_WORD;
        };
    }

    private static boolean answered(CommitResult committed) {
        return committed instanceof CommitResult.Settled settled && settled.end() == MentorAttempt.EndReason.ANSWERED;
    }

    /**
     * Commits a post. A source of it that went after the commit's basis check rolls that commit back. The attempt
     * then ends with a changed basis, so no later claim meets the same refusal.
     */
    static CommitResult commitStanding(MentorBoardAttempts attempts, BoardAttemptLease lease, Outcome outcome) {
        try {
            return attempts.commit(lease, outcome);
        } catch (BoardFeedbackStore.SourceGone gone) {
            log.atInfo()
                    .addKeyValue("event.name", "mentor.review.board_source_gone")
                    .addKeyValue("workspace.id", lease.board().workspaceId())
                    .addKeyValue("mentor.attempt.id", lease.attemptId())
                    .addKeyValue("mentor.attempt.epoch", lease.leaseEpoch())
                    .log("A row that the board feedback rests on went before its commit; the attempt ends");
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

    /** A board review writes only its post. */
    private static ReviewDecision decision(ReviewOutcome post) {
        return new ReviewDecision(ReviewOutcome.NOT_RUN, post);
    }

    private static String resource(String path) {
        try {
            return new ClassPathResource(path).getContentAsString(StandardCharsets.UTF_8);
        } catch (IOException missing) {
            throw new UncheckedIOException(missing);
        }
    }
}
