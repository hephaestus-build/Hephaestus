package de.tum.cit.aet.hephaestus.mentor.adapter;

import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunBand;
import de.tum.cit.aet.hephaestus.agentruns.run.call.AttemptCallBilling;
import de.tum.cit.aet.hephaestus.agentruns.run.call.AttemptCallFence;
import de.tum.cit.aet.hephaestus.agentruns.run.call.AttemptCallLimits;
import de.tum.cit.aet.hephaestus.agentruns.run.call.AttemptCallScope;
import de.tum.cit.aet.hephaestus.agentruns.run.call.CallAttempt;
import de.tum.cit.aet.hephaestus.agentruns.run.call.CallSource;
import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelTarget;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelUsage;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorCallSources;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorCallSources.Source;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorDispatchFence;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewModelCalls;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService;
import de.tum.cit.aet.hephaestus.reviews.spi.BoardReviewUse;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshotQuery;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * The model calls of a mentor attempt, whose number is its lease epoch. An attempt has no run: its live lease holds it.
 * It answers one sealed review in that review's workspace, for a board.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class MentorAttemptCalls implements AttemptCallScope, AttemptCallBilling, AttemptCallFence, AttemptCallLimits {
    /** How many times what its runner asks an epoch's calls may take before the proxy refuses them. */
    static final int WORK_MARGIN = 2;

    /** A board's runner asks once, and once more when a reply fails its check. */
    static final int BOARD_CALLS_PER_EPOCH = 2;

    private final MentorCallSources sources;
    private final MentorDispatchFence fence;
    private final MentorReviewRoutes boardRoutes;
    private final BoardReviewUse reviewUse;
    private final ReviewSnapshotQuery reviews;
    private final RunModelUsage usage;
    private final ResultAdmissionService admissions;

    @Override
    public CallSource source() {
        return CallSource.MENTOR;
    }

    @Override
    public Optional<AgentRunBand> band(CallAttempt attempt) {
        return Optional.of(AgentRunBand.BACKGROUND);
    }

    @Override
    public boolean holds(CallAttempt attempt) {
        return sourceOf(attempt) != null;
    }

    /** Check the board route and the choices of everyone whose words the review captured on each call. */
    @Override
    public @Nullable Refusal refusal(CallAttempt attempt, ModelTarget model) {
        Source source = sourceOf(attempt);
        long workspace = attempt.workspaceId();
        if (source == null || workspace != source.workspaceId()) return Refusal.AI_CHOICE;
        var use = reviewUse.boardUse(workspace, source.reviewId(), false);
        if (use == BoardReviewUse.Refused.BOARD_REVIEWS_OFF) return Refusal.BOARD_REVIEWS_OFF;
        if (!(use instanceof BoardReviewUse.Allowed allowed)) return Refusal.AI_CHOICE;
        var board = new ReviewScope.Board(workspace, source.boardId());
        if (MentorReviewRoutes.frozen(workspace, model)
                .filter(route -> boardRoutes.routesBoard(board, route, allowed))
                .isEmpty()) return Refusal.AI_CHOICE;
        return admissions.writerRefusesAi(workspace, source.reviewId()) ? Refusal.INPUTS_GONE : null;
    }

    /** The copy fence makes an erasure wait for the ledger write. */
    @Override
    public Optional<Bill> bill(CallAttempt attempt, @Nullable PracticeSession session) {
        if (!sources.holdForCall(attempt.id(), attempt.number())) return Optional.empty();
        return Optional.ofNullable(sourceOf(attempt)).map(source -> new Bill(source.reviewId(), null, null, null));
    }

    /** Sends only a call that names the session of the review that it sends, whose read the fence checks again. */
    @Override
    public Sent send(CallAttempt attempt, ModelTarget model, Runnable send) {
        var route = MentorReviewRoutes.frozen(attempt.workspaceId(), model).orElse(null);
        @Nullable String session = attempt.part();
        if (route == null || session == null) return Sent.ENDED;
        return switch (fence.send(
                attempt.id(), attempt.number(), route, ReviewModelCalls.Session.valueOf(session), send)) {
            case SENT -> Sent.SENT;
            case BUSY -> Sent.BUSY;
            case ENDED -> Sent.ENDED;
        };
    }

    /** The proxy allows at most twice the calls that the board runner can make in a lease epoch. */
    @Override
    public Hold hold(CallAttempt attempt, Call call) {
        Source source = sourceOf(attempt);
        // A lapsed lease is refused by the ownership check.
        if (source == null) return Hold.NONE;
        long workspace = attempt.workspaceId();
        if (source.workspaceId() != workspace
                || reviews.find(workspace, source.reviewId())
                        .filter(found -> found.kind() != ReviewKind.SCAN)
                        .isEmpty()) throw new Refused(Reason.BUDGET);
        long most = (long) WORK_MARGIN * BOARD_CALLS_PER_EPOCH;
        if (usage.mentorAttemptCalls(workspace, attempt.id(), attempt.number()) >= most)
            throw new Refused(Reason.WORK_SPENT);
        return Hold.NONE;
    }

    /** The owner of the attempt while its lease holds at the call's epoch; null after that. */
    private @Nullable Source sourceOf(CallAttempt attempt) {
        return sources.source(attempt.id(), attempt.number()).orElse(null);
    }
}
