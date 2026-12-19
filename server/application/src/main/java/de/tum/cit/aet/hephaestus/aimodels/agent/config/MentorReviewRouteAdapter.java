package de.tum.cit.aet.hephaestus.aimodels.agent.config;

import de.tum.cit.aet.hephaestus.agentruns.usage.UsageFundingSource;
import de.tum.cit.aet.hephaestus.aimodels.agent.catalog.LlmModelResolver;
import de.tum.cit.aet.hephaestus.aimodels.agent.catalog.ResolvedLlmModel;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.mentor.spi.FrozenRoute;
import de.tum.cit.aet.hephaestus.mentor.spi.ModelCatalog;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewRouteAdmission;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewScope;
import de.tum.cit.aet.hephaestus.mentor.spi.RouteAdmission;
import de.tum.cit.aet.hephaestus.mentor.spi.SealedReviewRef;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.TeamAiReviewCheck;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * The model route of a sealed review's mentor work: the workspace's practice review model, as it routes for the scope
 * now. Mentor work for one person stays within their AI choice and has no route without one. A team's review routes
 * only to the course-approved model, the workspace's team model ({@link MemberAiRoutingAdapter#isTeamModel}).
 * A work place's review uses the workspace's practice review model without a member. The team AI rule can refuse
 * all three routes before the mentor makes a call.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class MentorReviewRouteAdapter implements ReviewRouteAdmission {
    private final MemberAiRoutingAdapter routing;
    private final LlmModelResolver models;
    private final TeamAiReviewCheck teamAi;

    /** The model of a route, read again: its connection and the live settings that a call needs. */
    public record Routed(LlmModelResolver.ConnectionRef ref, ResolvedLlmModel model) {}

    @Override
    @Transactional(readOnly = true)
    public RouteAdmission admitReview(ReviewScope scope, SealedReviewRef review) {
        if (!teamAi.permits(review.workspaceId(), review.reviewId()))
            return new RouteAdmission.Refused("TEAM_AI_NOT_PERMITTED");
        var routed = routed(scope, review.workspaceId()).orElse(null);
        if (routed == null)
            return new RouteAdmission.Refused(scope instanceof ReviewScope.Team ? "NOT_TEAM_MODEL" : "NO_ROUTE");
        var ref = routed.ref();
        return new RouteAdmission.Admitted(FrozenRoute.workspace(
                review.workspaceId(),
                catalog(Objects.requireNonNull(ref.scope())),
                Objects.requireNonNull(ref.modelId()),
                Objects.requireNonNull(ref.connectionId())));
    }

    @Override
    @Transactional(readOnly = true)
    public boolean routes(ReviewScope scope, SealedReviewRef review, FrozenRoute frozen) {
        return still(scope, review, frozen).isPresent();
    }

    /**
     * Whether a team's review routes to {@code call} now, the rule that admits the attempt's route
     * ({@link #admitReview}). It does not ask the team AI rule: the caller does, which names that refusal.
     */
    @Transactional(readOnly = true)
    public boolean routesTeam(ReviewScope.Team team, LlmModelResolver.ConnectionRef call) {
        return routed(team, team.workspaceId())
                .filter(found -> found.ref().scope() == call.scope()
                        && Objects.equals(found.ref().modelId(), call.modelId())
                        && Objects.equals(found.ref().connectionId(), call.connectionId()))
                .isPresent();
    }

    /**
     * The route as it stands now, only while it is still {@code frozen}: a call reads the model's connection scope, its
     * protocol and its limits here, and a route that moved since the attempt froze it is not called.
     */
    @Transactional(readOnly = true)
    public Optional<Routed> current(ReviewScope scope, SealedReviewRef review, FrozenRoute frozen) {
        return still(scope, review, frozen);
    }

    // Self-invocation bypasses Spring's transactional proxy, so both public reads share this one check.
    private Optional<Routed> still(ReviewScope scope, SealedReviewRef review, FrozenRoute frozen) {
        if (frozen.payer() != FrozenRoute.Payer.WORKSPACE
                || !Objects.equals(frozen.workspaceId(), review.workspaceId())
                || !teamAi.permits(review.workspaceId(), review.reviewId())) return Optional.empty();
        return routed(scope, review.workspaceId())
                .filter(found -> catalog(Objects.requireNonNull(found.ref().scope())) == frozen.catalog()
                        && Objects.equals(found.ref().modelId(), frozen.modelId())
                        && Objects.equals(found.ref().connectionId(), frozen.connectionId()));
    }

    /** The catalog that numbers a connection of this scope and its models. */
    public static ModelCatalog catalog(UsageFundingSource scope) {
        return switch (scope) {
            case INSTANCE -> ModelCatalog.INSTANCE;
            case WORKSPACE -> ModelCatalog.WORKSPACE;
        };
    }

    private Optional<Routed> routed(ReviewScope scope, long workspace) {
        var binding = switch (scope) {
            case ReviewScope.Personal(long account) ->
                routing.binding(workspace, ModelPurpose.PRACTICE_REVIEW, account);
            case ReviewScope.Team(long teamWorkspace, var ignored) ->
                teamWorkspace != workspace
                        ? Optional.<WorkspaceModelAssignment>empty()
                        : routing.binding(workspace, ModelPurpose.PRACTICE_REVIEW, null)
                                .filter(found -> routing.isTeamModel(workspace, found));
            // A work place has no member whose AI choice could narrow the route: it takes the workspace's own model.
            case ReviewScope.WorkPlace(long placeWorkspace, var ignored) ->
                placeWorkspace != workspace
                        ? Optional.<WorkspaceModelAssignment>empty()
                        : routing.binding(workspace, ModelPurpose.PRACTICE_REVIEW, null);
        };
        return binding.flatMap(found -> {
            var ref = models.connectionRef(found);
            var model = models.resolveIfAvailable(found);
            if (model == null || ref.scope() == null || ref.modelId() == null || ref.connectionId() == null)
                return Optional.empty();
            return Optional.of(new Routed(ref, model));
        });
    }
}
