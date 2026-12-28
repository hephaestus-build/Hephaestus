package de.tum.cit.aet.hephaestus;

import de.tum.cit.aet.hephaestus.accounts.access.WorkspaceElevationContext;
import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditEntityType;
import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditFilter;
import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditQuery;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelRoutes;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelUse;
import de.tum.cit.aet.hephaestus.agentruns.usage.LlmBudgetBlockReason;
import de.tum.cit.aet.hephaestus.aimodels.config.ModelAssignmentService;
import de.tum.cit.aet.hephaestus.aimodels.config.ModelPurpose;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmBudgetService;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionCatalog;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.delivery.notices.WorkspaceNoticeDTO;
import de.tum.cit.aet.hephaestus.delivery.notices.WorkspaceNoticesPurgeContributor;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackReadService;
import de.tum.cit.aet.hephaestus.platform.egress.SilentModeQuery;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.catalog.PracticeReleaseService;
import de.tum.cit.aet.hephaestus.practices.catalog.dto.PracticeReleaseProposalDTO;
import de.tum.cit.aet.hephaestus.practices.practice.feedbackmode.FeedbackModeRollupService;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeQueries;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewHealthService;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewHealthDTO;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackSending;
import de.tum.cit.aet.hephaestus.reviews.spi.PracticeDeliveryStatus;
import de.tum.cit.aet.hephaestus.work.workspace.adapter.WorkspaceReviewRepositories;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.spi.DataHandlingTier;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceQueries;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.util.List;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
class WorkspaceOverviewService {

    private final WorkspaceQueries workspaces;
    private final WorkspaceReviewRepositories sources;
    private final ReviewHealthService reviewHealth;
    private final ReviewPracticeQueries practices;
    private final PracticeReleaseService releases;
    private final FeedbackSending sending;
    private final FeedbackReadService delivery;
    private final ConfigAuditQuery audit;
    private final FeedbackModeRollupService feedbackModes;
    private final ConnectionCatalog connectionCatalog;
    private final WorkspaceNoticesPurgeContributor notices;
    private final RunModelRoutes routes;
    private final ModelAssignmentService assignments;
    private final LlmBudgetService budgets;
    private final SilentModeQuery silentMode;
    private final Clock clock;
    private final MeterRegistry metrics;

    WorkspaceOverviewDTO overview(WorkspaceContext workspace, long reader) {
        long id = workspace.id();
        return new WorkspaceOverviewDTO(
                clock.instant(),
                check("reviews", () -> reviews(workspace, reader)),
                check("feedback", () -> feedback(id)),
                check("models", () -> models(workspace)),
                check("integrations", () -> integrations(id)),
                check("silent_mode", silentMode::isSilentModeEngaged),
                check("comment_delivery", () -> delivery.hasUnresolvedCommentDelivery(id)),
                check("practices", () -> !practices.inUse(id).isEmpty()),
                WorkspaceElevationContext.isElevated(id)
                        ? Boolean.FALSE
                        : check("first_review", () -> reviewHealth.hasFinishedOwnReview(id, reader)),
                check(
                        "practice_updates",
                        () -> releases.list(workspace, false).stream()
                                .filter(PracticeReleaseProposalDTO::pending)
                                .count()));
    }

    boolean needsAttention(WorkspaceContext workspace, long reader) {
        var reviews = check("reviews", () -> reviews(workspace, reader));
        var integrations = check("integrations", () -> integrations(workspace.id()));
        var models = check("models", () -> models(workspace));
        return Boolean.TRUE.equals(
                        check("comment_delivery", () -> delivery.hasUnresolvedCommentDelivery(workspace.id())))
                || (reviews != null && !reviews.faults().isEmpty())
                || (integrations != null && !integrations.faults().isEmpty())
                || (models != null
                        && (models.budgetReached()
                                || models.unpricedUsage()
                                || models.reviewUnavailable()
                                || models.chatUnavailable()));
    }

    private WorkspaceOverviewDTO.OverviewReviewState reviews(WorkspaceContext workspace, long reader) {
        var features = workspaces.findById(workspace.id()).orElseThrow().features();
        List<ReviewHealthDTO.Code> faults = reviewHealth.health(workspace, reader).stream()
                .map(ReviewHealthDTO.Problem::code)
                .filter(code -> switch (code) {
                    case REVIEWS_OFF, AUTOMATIC_REVIEWS_OFF, DELIVERY_PAUSED, FEEDBACK_OFF -> false;
                    case NO_MODEL ->
                        features.practicesEnabled()
                                && (features.eventReviewsEnabled() || features.requestReviewsEnabled());
                    default -> true;
                })
                .distinct()
                .toList();
        return new WorkspaceOverviewDTO.OverviewReviewState(
                features.practicesEnabled() && features.eventReviewsEnabled(),
                features.practicesEnabled() && features.requestReviewsEnabled(),
                !sources.setupOpen(workspace.id()),
                faults);
    }

    private WorkspaceOverviewDTO.OverviewFeedbackState feedback(long workspaceId) {
        var modes = feedbackModes.rollup(workspaceId);
        boolean paused = sending.of(workspaceId).status() == PracticeDeliveryStatus.PAUSED;
        return new WorkspaceOverviewDTO.OverviewFeedbackState(
                paused,
                modes.automatic() + modes.automaticWorkCopyOff() > 0,
                modes.onRequest() > 0,
                modes.automatic() > 0,
                paused ? check("feedback_pause", () -> pause(workspaceId)) : null);
    }

    private WorkspaceOverviewDTO.@Nullable OverviewFeedbackPause pause(long workspaceId) {
        var filter = new ConfigAuditFilter(
                List.of(ConfigAuditEntityType.PRACTICE_REVIEW_SETTINGS),
                Long.toString(workspaceId),
                "deliveryStatus",
                null,
                null,
                null,
                null);
        return audit.listForWorkspace(workspaceId, filter, null, 1).content().stream()
                .findFirst()
                .map(entry -> new WorkspaceOverviewDTO.OverviewFeedbackPause(
                        entry.occurredAt(),
                        entry.actor() == null ? null : entry.actor().displayName()))
                .orElse(null);
    }

    private WorkspaceOverviewDTO.OverviewIntegrationState integrations(long workspaceId) {
        var connected = connectionCatalog.catalog(workspaceId).stream()
                .filter(entry -> entry.connectionState() == ConnectionState.ACTIVE)
                .map(entry -> entry.kind())
                .toList();
        List<WorkspaceNoticeDTO> open = notices.list(workspaceId).stream()
                .filter(notice ->
                        notice.closedAt() == null && notice.cause() != ConnectionProblemType.CREDENTIAL_EXPIRING)
                .toList();
        return new WorkspaceOverviewDTO.OverviewIntegrationState(connected, open);
    }

    private WorkspaceOverviewDTO.OverviewModelState models(WorkspaceContext workspace) {
        long id = workspace.id();
        var review = routes.route(id, RunModelUse.PRACTICE_REVIEW, null)
                .filter(route -> route.tier().isWithin(DataHandlingTier.CLOUD));
        var chat = routes.route(id, RunModelUse.CONVERSATION, null)
                .filter(route -> route.tier().isWithin(DataHandlingTier.CLOUD));
        var reviewBudget = review.map(route -> budgets.verdict(id, route)).orElse(LlmBudgetBlockReason.NONE);
        var chatBudget = chat.map(route -> budgets.verdict(id, route)).orElse(LlmBudgetBlockReason.NONE);
        var unavailable = assignments.getBindings(workspace).stream()
                .filter(binding -> binding.isEnabled() && !assignments.isReady(binding))
                .map(binding -> binding.getPurpose())
                .toList();
        return new WorkspaceOverviewDTO.OverviewModelState(
                review.isPresent(),
                chat.isPresent(),
                reviewBudget == LlmBudgetBlockReason.NOT_CHOSEN,
                reviewBudget == LlmBudgetBlockReason.EXHAUSTED || chatBudget == LlmBudgetBlockReason.EXHAUSTED,
                reviewBudget == LlmBudgetBlockReason.UNPRICED_USAGE_BLOCKED
                        || chatBudget == LlmBudgetBlockReason.UNPRICED_USAGE_BLOCKED,
                unavailable.contains(ModelPurpose.PRACTICE_REVIEW),
                unavailable.contains(ModelPurpose.CONVERSATION));
    }

    private <T> @Nullable T check(String part, Supplier<@Nullable T> read) {
        try {
            return read.get();
        } catch (AccessDeniedException denied) {
            throw denied;
        } catch (RuntimeException failure) {
            metrics.counter("hephaestus.workspace.overview.check.failures", "part", part)
                    .increment();
            return null;
        }
    }
}
