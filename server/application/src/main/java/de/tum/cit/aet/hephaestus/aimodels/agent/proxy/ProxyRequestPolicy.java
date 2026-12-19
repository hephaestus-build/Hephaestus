package de.tum.cit.aet.hephaestus.aimodels.agent.proxy;

import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelTarget;
import de.tum.cit.aet.hephaestus.agentruns.usage.UsageFundingSource;
import de.tum.cit.aet.hephaestus.aimodels.agent.catalog.EgressPolicy;
import de.tum.cit.aet.hephaestus.aimodels.agent.catalog.LlmModelResolver;
import de.tum.cit.aet.hephaestus.aimodels.agent.config.MemberAiRoutingAdapter;
import de.tum.cit.aet.hephaestus.aimodels.agent.config.MentorReviewRouteAdapter;
import de.tum.cit.aet.hephaestus.aimodels.agent.proxy.drafting.ProductFeedbackDraftCalls;
import de.tum.cit.aet.hephaestus.aimodels.agent.usage.UsageSourceType;
import de.tum.cit.aet.hephaestus.core.exception.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnAgentRuntime;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.ConversationTurnAccess;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorCallSources;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewScope;
import de.tum.cit.aet.hephaestus.reviews.agent.job.ReviewJobCancellationReason;
import de.tum.cit.aet.hephaestus.reviews.agent.job.ReviewJobLifecycleService;
import de.tum.cit.aet.hephaestus.reviews.agent.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.reviews.agent.job.ReviewJobStateConflictException;
import de.tum.cit.aet.hephaestus.reviews.agent.job.ReviewMemberAiPolicy;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.TeamAiReviewCheck;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Recheck the live choice before each proxy request; queued snapshots are not permission. */
@Service
@ConditionalOnAgentRuntime
@RequiredArgsConstructor
class ProxyRequestPolicy {
    private final ProductFeedbackDraftCalls drafts;
    private final LlmModelResolver resolver;
    private final EgressPolicy egress;
    private final ReviewJobRepository jobs;
    private final ConversationTurnAccess turns;
    private final ReviewMemberAiPolicy reviews;
    private final MemberAiRoutingAdapter routing;
    private final TeamAiReviewCheck teamAi;
    private final ReviewJobLifecycleService lifecycle;
    private final MentorCallSources mentorCalls;
    private final MentorReviewRouteAdapter teamRoutes;

    void validateTarget(String baseUrl) {
        egress.validate(baseUrl);
    }

    /**
     * Why the call may not be sent now, or null when it may. A review call of team work that no team AI rule permits is
     * {@link ProxyRefusal#TEAM_AI_NOT_PERMITTED}, whatever its members chose; every other refusal is
     * {@link ProxyRefusal#AI_CHOICE}. A read that fails throws: it is no refusal, and the call is not sent.
     */
    @Transactional(readOnly = true)
    public @Nullable ProxyRefusal refusal(ProxyRouting request) {
        Long workspaceId = request.workspaceId();
        if (request.attempt().sourceType() == UsageSourceType.REVIEW_JOB && workspaceId != null)
            return reviewRefusal(workspaceId, request);
        if (request.attempt().sourceType() == UsageSourceType.MENTOR_ATTEMPT) return mentorRefusal(request);
        return allows(request) ? null : ProxyRefusal.AI_CHOICE;
    }

    /**
     * Ends the review job of a call that the team AI rule refused, with the rule's reason, so settlement takes the reason
     * from the job and never from a later read of the setting. An admitted job is left to its next claim, which withholds
     * its destinations with the same cause. Call it outside a transaction: the cancel commits on its own.
     */
    public void endTeamRefusedJob(ProxyRouting request) {
        Long workspaceId = request.workspaceId();
        if (workspaceId == null || request.attempt().sourceType() != UsageSourceType.REVIEW_JOB) return;
        var job = jobs.findCall(request.attempt().sourceId(), workspaceId).orElse(null);
        if (job == null || job.admitted()) return;
        try {
            lifecycle.cancel(workspaceId, job.id(), ReviewJobCancellationReason.TEAM_AI_NOT_PERMITTED);
        } catch (ReviewJobStateConflictException | EntityNotFoundException ended) {
            // The attempt ended on its own first; its settlement keeps that ending.
        }
    }

    /**
     * A mentor attempt's call, while its lease holds at the call's epoch. Team work that no team AI rule permits is
     * refused as a review's is, whatever else holds. A person's review call is sent on the workspace that the review
     * belongs to, on a model that the person's own AI choice permits there. A work place's
     * call is sent on the review's workspace, on a model with a declared data-handling tier and no member's choice. A
     * team's call is sent on the review's workspace, on the model that its review routes to. The attempt's dispatch
     * fence decides again around the send.
     */
    private @Nullable ProxyRefusal mentorRefusal(ProxyRouting request) {
        var attempt = request.attempt();
        var source = mentorCalls.source(attempt.sourceId(), attempt.number()).orElse(null);
        Long workspaceId = request.workspaceId();
        return switch (source) {
            case null -> ProxyRefusal.AI_CHOICE;
            case MentorCallSources.Source.Team team -> {
                if (!Objects.equals(workspaceId, team.workspaceId())) yield ProxyRefusal.AI_CHOICE;
                if (!teamAi.permits(team.workspaceId(), team.reviewId())) yield ProxyRefusal.TEAM_AI_NOT_PERMITTED;
                var scope = new ReviewScope.Team(team.workspaceId(), team.teamId());
                yield teamRoutes.routesTeam(scope, model(request)) ? null : ProxyRefusal.AI_CHOICE;
            }
            // A work place has no member to ask: only the workspace's own review models serve it.
            case MentorCallSources.Source.WorkPlace place -> {
                if (workspaceId == null || !workspaceId.equals(place.workspaceId())) yield ProxyRefusal.AI_CHOICE;
                if (!teamAi.permits(workspaceId, place.reviewId())) yield ProxyRefusal.TEAM_AI_NOT_PERMITTED;
                yield routing.allows(workspaceId, null, model(request)) ? null : ProxyRefusal.AI_CHOICE;
            }
            case MentorCallSources.Source.Personal personal -> {
                UUID review = personal.reviewId();
                if (workspaceId == null || review == null || !workspaceId.equals(personal.workspaceId()))
                    yield ProxyRefusal.AI_CHOICE;
                if (!teamAi.permits(workspaceId, review)) yield ProxyRefusal.TEAM_AI_NOT_PERMITTED;
                yield routing.allows(workspaceId, personal.accountId(), model(request)) ? null : ProxyRefusal.AI_CHOICE;
            }
        };
    }

    private @Nullable ProxyRefusal reviewRefusal(long workspaceId, ProxyRouting request) {
        var job = jobs.findCall(request.attempt().sourceId(), workspaceId).orElse(null);
        if (job == null) return ProxyRefusal.AI_CHOICE;
        if (!teamAi.permits(workspaceId, job.reviewId())) return ProxyRefusal.TEAM_AI_NOT_PERMITTED;
        var target = new ModelTarget(
                request.connectionScope(), request.connectionId(), request.modelId(), request.workspaceId());
        return reviews.allows(job, target) ? null : ProxyRefusal.AI_CHOICE;
    }

    private static LlmModelResolver.ConnectionRef model(ProxyRouting request) {
        return new LlmModelResolver.ConnectionRef(
                request.connectionScope(), request.connectionId(), request.modelId(), request.workspaceId());
    }

    private boolean allows(ProxyRouting request) {
        Long workspaceId = request.workspaceId();
        var attempt = request.attempt();
        if (attempt.sourceType() == UsageSourceType.PRODUCT_FEEDBACK_DRAFT)
            return workspaceId == null
                    && request.connectionScope() == UsageFundingSource.INSTANCE
                    && drafts.waiting(attempt.sourceId(), attempt.number())
                            .filter(call -> Objects.equals(request.modelId(), call.llmModelId()))
                            .isPresent();
        if (attempt.sourceType() == UsageSourceType.PROBE)
            return attempt.runId() == null
                    && attempt.number() == 0
                    && resolver.resolveProbeCredential(new LlmModelResolver.ConnectionRef(
                                    request.connectionScope(), request.connectionId(), request.modelId(), workspaceId))
                            != null;
        if (workspaceId == null) return false;
        var model = model(request);
        return switch (attempt.sourceType()) {
            // reviewRefusal() decides a review call; the other two are decided above.
            case REVIEW_JOB, PRODUCT_FEEDBACK_DRAFT, PROBE -> false;
            // A personal call has no workspace and no admission path yet, so it is refused here.
            case PERSONAL_CONVERSATION -> false;
            // mentorRefusal() decides a mentor call.
            case MENTOR_ATTEMPT -> false;
            case CONVERSATION_TURN ->
                turns.findAccountId(workspaceId, attempt.sourceId())
                        .filter(account -> routing.allows(workspaceId, account, model))
                        .isPresent();
            // Past ledger rows only: no call bills a practice script source.
            case PRACTICE_SCRIPT_DECISION, PRACTICE_SCRIPT_EMBEDDING, PRACTICE_SCRIPT_RERANKING -> false;
        };
    }
}
