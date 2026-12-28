package de.tum.cit.aet.hephaestus;

import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditEntityType;
import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditFilter;
import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditQuery;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelRoutes;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelUse;
import de.tum.cit.aet.hephaestus.agentruns.usage.LlmBudgetBlockReason;
import de.tum.cit.aet.hephaestus.agentruns.usage.UsageFundingSource;
import de.tum.cit.aet.hephaestus.aimodels.config.ModelAssignmentService;
import de.tum.cit.aet.hephaestus.aimodels.config.ModelPurpose;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmBudgetService;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionCatalog;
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
import de.tum.cit.aet.hephaestus.reviews.review.ReviewFilterParams;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewHealthService;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewSummaryQueryService;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewHealthDTO;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackSending;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.spi.PracticeDeliveryStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.work.workspace.WorkspaceWorkSources;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.spi.DataHandlingTier;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceQueries;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;

@Service
@ConditionalOnServerRole
@Slf4j
@RequiredArgsConstructor
class WorkspaceOverviewService {

    private static final ReviewFilterParams FIRST_WORKSPACE_REVIEW = new ReviewFilterParams(
            List.of(ReviewStatus.COMPLETE, ReviewStatus.PARTIAL),
            ReviewKind.ITEM,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null);

    private final WorkspaceQueries workspaces;
    private final AgentRuns runs;
    private final WorkspaceWorkSources sources;
    private final ReviewHealthService reviewHealth;
    private final ReviewSummaryQueryService reviewSummaries;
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
        var now = clock.instant();
        return new WorkspaceOverviewDTO(
                now,
                check("reviews", () -> reviews(workspace, reader)),
                check("feedback", () -> feedback(id)),
                check("models", () -> models(workspace, true)),
                check("integrations", () -> integrations(id)),
                check("silent_mode", silentMode::isSilentModeEngaged),
                check("comment_delivery", () -> commentDelivery(id, now)),
                check("practices", () -> !practices.inUse(id).isEmpty()),
                check("first_review", () -> reviewSummaries.count(id, FIRST_WORKSPACE_REVIEW, reader) > 0),
                check("runs", () -> runs.hasOverviewRuns(id)),
                check("practice_updates", () -> practiceUpdates(workspace)));
    }

    private WorkspaceOverviewDTO.OverviewCommentDelivery commentDelivery(long workspaceId, Instant now) {
        var since = now.truncatedTo(ChronoUnit.DAYS).minus(29, ChronoUnit.DAYS);
        return new WorkspaceOverviewDTO.OverviewCommentDelivery(
                delivery.hasCommentDeliveryState(workspaceId, FeedbackState.FAILED, since, now),
                delivery.hasCommentDeliveryState(workspaceId, FeedbackState.UNCONFIRMED, since, now));
    }

    private WorkspaceOverviewDTO.OverviewPracticeUpdates practiceUpdates(WorkspaceContext workspace) {
        var pending = releases.list(workspace, false).stream()
                .filter(PracticeReleaseProposalDTO::pending)
                .toList();
        return new WorkspaceOverviewDTO.OverviewPracticeUpdates(
                pending.size(),
                pending.size() == 1 ? pending.getFirst().current().name() : null);
    }

    boolean needsAttention(WorkspaceContext workspace, long reader) {
        var reviews = check("reviews", () -> reviews(workspace, reader));
        var integrations = check("integrations", () -> integrations(workspace.id()));
        var models = check("models", () -> models(workspace, false));
        var deliveryState = check("comment_delivery", () -> commentDelivery(workspace.id(), clock.instant()));
        return (deliveryState != null && (deliveryState.failed() || deliveryState.unconfirmed()))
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
                Boolean.FALSE.equals(sources.setup(workspace.id()).open()),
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
                .filter(notice -> notice.closedAt() == null)
                .toList();
        return new WorkspaceOverviewDTO.OverviewIntegrationState(connected, open);
    }

    private WorkspaceOverviewDTO.OverviewModelState models(WorkspaceContext workspace, boolean includeDetails) {
        long id = workspace.id();
        var review = routes.route(id, RunModelUse.PRACTICE_REVIEW, null)
                .filter(route -> route.tier().isWithin(DataHandlingTier.CLOUD));
        var chat = routes.route(id, RunModelUse.CONVERSATION, null)
                .filter(route -> route.tier().isWithin(DataHandlingTier.CLOUD));
        var reviewBudget = review.map(route -> budgets.verdict(id, route)).orElse(LlmBudgetBlockReason.NONE);
        var chatBudget = chat.map(route -> budgets.verdict(id, route)).orElse(LlmBudgetBlockReason.NONE);
        var bindings = assignments.getBindings(workspace);
        var unavailable = bindings.stream()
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
                unavailable.contains(ModelPurpose.CONVERSATION),
                includeDetails && review.isPresent()
                        ? bindings.stream()
                                .filter(binding ->
                                        binding.getId().equals(review.get().assignmentId()))
                                .findFirst()
                                .map(binding -> binding.getWorkspaceModel() == null
                                        ? Objects.requireNonNull(binding.getInstanceModel())
                                                .getDisplayName()
                                        : binding.getWorkspaceModel().getDisplayName())
                                .orElse(null)
                        : null,
                includeDetails && review.isPresent()
                        ? review.get().funding() == UsageFundingSource.WORKSPACE
                                ? budgets.measuredWorkspaceSpend(id)
                                : budgets.measuredInstanceSpend(id)
                        : null);
    }

    private <T> @Nullable T check(String part, Supplier<@Nullable T> read) {
        try {
            return read.get();
        } catch (AccessDeniedException denied) {
            throw denied;
        } catch (RuntimeException failure) {
            log.warn(
                    "Workspace overview check failed: part={}, failureType={}",
                    part,
                    failure.getClass().getName());
            metrics.counter("hephaestus.workspace.overview.check.failures", "part", part)
                    .increment();
            return null;
        }
    }
}
