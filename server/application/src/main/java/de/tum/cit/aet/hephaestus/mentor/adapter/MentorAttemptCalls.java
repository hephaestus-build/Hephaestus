package de.tum.cit.aet.hephaestus.mentor.adapter;

import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunBand;
import de.tum.cit.aet.hephaestus.agentruns.run.call.AttemptCallBilling;
import de.tum.cit.aet.hephaestus.agentruns.run.call.AttemptCallFence;
import de.tum.cit.aet.hephaestus.agentruns.run.call.AttemptCallLimits;
import de.tum.cit.aet.hephaestus.agentruns.run.call.AttemptCallScope;
import de.tum.cit.aet.hephaestus.agentruns.run.call.CallAttempt;
import de.tum.cit.aet.hephaestus.agentruns.run.call.CallSource;
import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelTarget;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelRoutes;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelUsage;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorCallSources;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorCallSources.Source;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorDispatchFence;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewModelCalls;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.handler.SealedAdmissions;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshotQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.TeamAiReviewCheck;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * The model calls of a mentor attempt, whose number is its lease epoch. An attempt has no run: its live lease holds it.
 * It answers one sealed review in that review's workspace, a person's own, a team's or a work place's.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class MentorAttemptCalls implements AttemptCallScope, AttemptCallBilling, AttemptCallFence, AttemptCallLimits {
    /** How many times what its runner asks an epoch's calls may take before the proxy refuses them. */
    static final int WORK_MARGIN = 2;

    /**
     * How many model calls a person's mentor attempt makes in one lease epoch at most. A session makes one call, one lean
     * call when the output limit cut the answer, and two corrections. The work's session can start once more, when the
     * public history changed while it was written. The practice page's session runs once.
     */
    static final int CALLS_PER_EPOCH = 12;

    /** A team's runner asks once, and once more when a reply fails its check. */
    static final int TEAM_CALLS_PER_EPOCH = 2;

    private final MentorCallSources sources;
    private final MentorDispatchFence fence;
    private final MentorReviewRoutes teamRoutes;
    private final RunModelRoutes routes;
    private final TeamAiReviewCheck teamAi;
    private final ReviewSnapshotQuery reviews;
    private final RunModelUsage usage;
    private final SealedAdmissions admissions;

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

    /**
     * Team work that no team AI rule permits is refused as a review's is, whatever else holds. A person's review call is
     * sent on the workspace that the review belongs to, on a model that a review of the person may use there. A work
     * place's call is sent on the review's workspace, on a model with a declared data-handling tier; the choices of the
     * people that the review is about are asked with its route, which the dispatch fence reads. A team's call is sent on the review's workspace, on the model that its review routes to. The attempt's
     * dispatch fence decides again around the send.
     *
     * <p>Every call reads what the review captured, so it is refused too once somebody who wrote a part of it refuses AI.
     */
    @Override
    public @Nullable Refusal refusal(CallAttempt attempt, ModelTarget model) {
        Source source = sourceOf(attempt);
        if (source == null) return Refusal.AI_CHOICE;
        @Nullable Refusal refused = refusal(source, attempt.workspaceId(), model);
        if (refused != null) return refused;
        return admissions.writerRefusesAi(attempt.workspaceId(), Objects.requireNonNull(reviewOf(source)))
                ? Refusal.INPUTS_GONE
                : null;
    }

    private @Nullable Refusal refusal(Source source, long workspace, ModelTarget model) {
        return switch (source) {
            case Source.Team team -> {
                if (workspace != team.workspaceId()) yield Refusal.AI_CHOICE;
                if (!teamAi.permits(workspace, team.reviewId())) yield Refusal.TEAM_AI_NOT_PERMITTED;
                yield MentorReviewRoutes.frozen(workspace, model)
                                .filter(route ->
                                        teamRoutes.routesTeam(new ReviewScope.Team(workspace, team.teamId()), route))
                                .isPresent()
                        ? null
                        : Refusal.AI_CHOICE;
            }
            // The call names no member: only the workspace's own review models serve it.
            case Source.WorkPlace place -> {
                if (workspace != place.workspaceId()) yield Refusal.AI_CHOICE;
                if (!teamAi.permits(workspace, place.reviewId())) yield Refusal.TEAM_AI_NOT_PERMITTED;
                yield routes.allowsInReview(workspace, null, model) ? null : Refusal.AI_CHOICE;
            }
            case Source.Personal personal -> {
                UUID review = personal.reviewId();
                if (review == null || !Objects.equals(personal.workspaceId(), workspace)) yield Refusal.AI_CHOICE;
                if (!teamAi.permits(workspace, review)) yield Refusal.TEAM_AI_NOT_PERMITTED;
                yield routes.allowsInReview(workspace, personal.accountId(), model) ? null : Refusal.AI_CHOICE;
            }
        };
    }

    /**
     * Bills only under the copy fence and the owner's write fence ({@link MentorCallSources#holdForCall}): an erasure
     * that admitted first refuses the call, and one that admits later selects its row through the review.
     */
    @Override
    public Optional<Bill> bill(CallAttempt attempt, @Nullable Long practiceId) {
        if (!sources.holdForCall(attempt.id(), attempt.number())) return Optional.empty();
        return Optional.ofNullable(sourceOf(attempt)).map(source -> new Bill(reviewOf(source), null, null));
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

    /**
     * Admits the call only for an item review of its own workspace. The workspace's budget and usage rules hold it as
     * they hold the review's own calls. This bound holds the runner: the lease epoch's calls take at most what a
     * person's runner asks, and {@link #WORK_MARGIN} times what a team's asks.
     */
    @Override
    public Hold hold(CallAttempt attempt, Call call) {
        long most;
        @Nullable Long owning;
        Source source = sourceOf(attempt);
        // A lapsed lease: the ownership check refuses it with its own reason.
        if (source == null) return Hold.NONE;
        switch (source) {
            case Source.Personal personal -> {
                owning = personal.workspaceId();
                most = CALLS_PER_EPOCH;
            }
            case Source.Team team -> {
                owning = team.workspaceId();
                most = (long) WORK_MARGIN * TEAM_CALLS_PER_EPOCH;
            }
            // A work place's calls are not counted: the refusal and the dispatch fence decide them.
            case Source.WorkPlace _ -> {
                return Hold.NONE;
            }
        }
        long workspace = attempt.workspaceId();
        UUID review = reviewOf(source);
        if (review == null
                || !Objects.equals(owning, workspace)
                || reviews.find(workspace, review)
                        .filter(found -> found.kind() != ReviewKind.SCAN)
                        .isEmpty()) throw new Refused(Reason.BUDGET);
        if (usage.mentorAttemptCalls(workspace, attempt.id(), attempt.number()) >= most)
            throw new Refused(Reason.WORK_SPENT);
        return Hold.NONE;
    }

    /** The owner of the attempt while its lease holds at the call's epoch; null after that. */
    private @Nullable Source sourceOf(CallAttempt attempt) {
        return sources.source(attempt.id(), attempt.number()).orElse(null);
    }

    private static @Nullable UUID reviewOf(Source source) {
        return switch (source) {
            case Source.Personal personal -> personal.reviewId();
            case Source.Team team -> team.reviewId();
            case Source.WorkPlace place -> place.reviewId();
        };
    }
}
