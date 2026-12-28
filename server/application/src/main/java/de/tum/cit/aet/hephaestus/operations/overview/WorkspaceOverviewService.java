package de.tum.cit.aet.hephaestus.operations.overview;

import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditEntityType;
import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditFilter;
import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditQuery;
import de.tum.cit.aet.hephaestus.aimodels.usage.OverviewModels;
import de.tum.cit.aet.hephaestus.delivery.notices.WorkspaceNoticeDTO;
import de.tum.cit.aet.hephaestus.delivery.spi.WorkspaceNotices;
import de.tum.cit.aet.hephaestus.mentor.contract.CommentDeliveryChecks;
import de.tum.cit.aet.hephaestus.operations.metrics.OperationsMetrics;
import de.tum.cit.aet.hephaestus.platform.egress.SilentModeQuery;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeChecks;
import de.tum.cit.aet.hephaestus.reviews.review.WorkspaceActivity;
import de.tum.cit.aet.hephaestus.reviews.review.WorkspaceReviewChecks;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackSending;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.spi.PracticeDeliveryStatus;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.spi.ConnectedProvider;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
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

    private final WorkspaceReviewChecks reviewChecks;
    private final PracticeChecks practices;
    private final OverviewModels modelChecks;
    private final WorkspaceActivity runs;
    private final FeedbackSending sending;
    private final CommentDeliveryChecks delivery;
    private final ConfigAuditQuery audit;
    private final ConnectedProvider connections;
    private final WorkspaceNotices notices;
    private final SilentModeQuery silentMode;
    private final Clock clock;
    private final MeterRegistry metrics;

    WorkspaceOverviewDTO overview(WorkspaceContext workspace, long reader) {
        long id = workspace.id();
        var now = clock.instant();
        return new WorkspaceOverviewDTO(
                now,
                check("reviews", () -> reviewChecks.reviews(workspace, reader)),
                check("feedback", () -> feedback(id)),
                check("models", () -> modelChecks.models(workspace, true)),
                check("integrations", () -> integrations(id)),
                check("silent_mode", silentMode::isSilentModeEngaged),
                check("comment_delivery", () -> commentDelivery(id, now)),
                check("practices", () -> practices.hasPractices(id)),
                check("first_review", () -> reviewChecks.hasFirst(id, reader)),
                check("runs", () -> runs.hasOverviewRuns(id)),
                check("practice_updates", () -> practices.practiceUpdates(workspace)));
    }

    private WorkspaceOverviewDTO.OverviewCommentDelivery commentDelivery(long workspaceId, Instant now) {
        var since = now.truncatedTo(ChronoUnit.DAYS).minus(29, ChronoUnit.DAYS);
        return new WorkspaceOverviewDTO.OverviewCommentDelivery(
                delivery.hasCommentDeliveryState(workspaceId, FeedbackState.FAILED, since, now),
                delivery.hasCommentDeliveryState(workspaceId, FeedbackState.UNCONFIRMED, since, now));
    }

    boolean needsAttention(WorkspaceContext workspace, long reader) {
        var reviews = check("reviews", () -> reviewChecks.reviews(workspace, reader));
        var integrations = check("integrations", () -> integrations(workspace.id()));
        var models = check("models", () -> modelChecks.models(workspace, false));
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

    private WorkspaceOverviewDTO.OverviewFeedbackState feedback(long workspaceId) {
        var modes = practices.sendingModes(workspaceId);
        boolean paused = sending.of(workspaceId).status() == PracticeDeliveryStatus.PAUSED;
        return new WorkspaceOverviewDTO.OverviewFeedbackState(
                paused,
                modes.automatic(),
                modes.onRequest(),
                modes.workCopyEnabled(),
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
        var connected = connections.sourceStates(workspaceId).entrySet().stream()
                .filter(entry -> entry.getValue() != ConnectedProvider.SourceState.DISCONNECTED)
                .map(Map.Entry::getKey)
                .toList();
        List<WorkspaceNoticeDTO> open = notices.list(workspaceId).stream()
                .filter(notice -> notice.closedAt() == null)
                .toList();
        return new WorkspaceOverviewDTO.OverviewIntegrationState(connected, open);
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
            metrics.counter(OperationsMetrics.OVERVIEW_CHECK_FAILURES, "part", part)
                    .increment();
            return null;
        }
    }
}
