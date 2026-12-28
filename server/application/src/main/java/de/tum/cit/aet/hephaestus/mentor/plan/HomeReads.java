package de.tum.cit.aet.hephaestus.mentor.plan;

import de.tum.cit.aet.hephaestus.mentor.feedback.page.PracticePageFeedbackService;
import de.tum.cit.aet.hephaestus.mentor.feedback.page.PracticePageFeedbackService.HomeFeedbackPreviewDTO;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContextHolder;
import de.tum.cit.aet.hephaestus.workspaces.spi.MemberWorkspaces;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Function;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.slf4j.LoggerFactory;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;

@Service
@ConditionalOnServerRole
class HomeReads {
    private final MemberWorkspaces memberships;
    private final PracticePageFeedbackService feedback;
    private final OwnMentoringPlans plans;
    private final MeterRegistry meters;
    private final Clock clock;

    HomeReads(
            MemberWorkspaces memberships,
            PracticePageFeedbackService feedback,
            OwnMentoringPlans plans,
            MeterRegistry meters,
            Clock clock) {
        this.memberships = memberships;
        this.feedback = feedback;
        this.plans = plans;
        this.meters = meters;
        this.clock = clock;
    }

    record HomeWorkspaceDTO(@NonNull String slug, @NonNull String name) {}

    record HomeFeedbackDTO(
            @NonNull HomeWorkspaceDTO workspace, @NonNull HomeFeedbackPreviewDTO feedback) {}

    record HomePlanDTO(
            @NonNull HomeWorkspaceDTO workspace,
            @NonNull OwnMentoringPlanDTO plan,
            @NonNull HomePlanState state,
            @Nullable String nextMilestone,
            @Nullable Instant nextDueAt) {}

    enum HomePlanState {
        RUNNING,
        FINISHED,
        PAST
    }

    record HomeFeedbackListDTO(
            @NonNull List<HomeFeedbackDTO> feedback,
            @NonNull List<HomeWorkspaceDTO> unavailable) {}

    record HomePlansDTO(
            @NonNull List<HomePlanDTO> plans, @NonNull List<HomeWorkspaceDTO> unavailable) {}

    HomeFeedbackListDTO feedback(long accountId) {
        var unavailable = new ArrayList<HomeWorkspaceDTO>();
        var rows = collect(
                accountId,
                unavailable,
                workspace -> feedback.previews(workspace.id(), accountId).stream()
                        .map(card -> new HomeFeedbackDTO(ref(workspace), card))
                        .toList());
        rows.sort(Comparator.comparing((HomeFeedbackDTO row) -> row.feedback().preparedAt())
                .reversed()
                .thenComparing(row -> row.workspace().slug())
                .thenComparing(row -> row.feedback().id()));
        return new HomeFeedbackListDTO(rows, unavailable);
    }

    HomePlansDTO plans(long accountId) {
        var unavailable = new ArrayList<HomeWorkspaceDTO>();
        var rows = collect(
                accountId,
                unavailable,
                workspace -> plans.list(workspace.id(), accountId).stream()
                        .map(plan -> describe(ref(workspace), plan))
                        .toList());
        rows.sort(Comparator.comparing(HomePlanDTO::nextDueAt, Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(row -> row.plan().plan().name()));
        return new HomePlansDTO(rows, unavailable);
    }

    boolean hasNew(long accountId) {
        return collect(accountId, new ArrayList<>(), workspace -> {
                    boolean hasNew =
                            feedback.hasNew(workspace.id(), accountId) || plans.hasNew(workspace.id(), accountId);
                    return hasNew ? List.of(Boolean.TRUE) : List.<Boolean>of();
                })
                .stream()
                .findAny()
                .isPresent();
    }

    private HomePlanDTO describe(HomeWorkspaceDTO workspace, OwnMentoringPlanDTO plan) {
        var definition = plan.plan();
        var milestones = plan.inAudience() ? plan.ownMilestones() : List.<OwnMentoringPlanDTO.OwnMilestoneDTO>of();
        var next = milestones.stream()
                .filter(milestone -> milestone.status() == OwnMilestoneStatus.OPEN)
                .min(Comparator.comparing(OwnMentoringPlanDTO.OwnMilestoneDTO::date));
        var lastDay = milestones.stream()
                .filter(milestone -> milestone.status() == OwnMilestoneStatus.OPEN)
                .map(OwnMentoringPlanDTO.OwnMilestoneDTO::date)
                .filter(date -> date.isAfter(definition.endsOn()))
                .max(Comparator.naturalOrder())
                .orElse(definition.endsOn());
        var state = next.isEmpty()
                ? HomePlanState.FINISHED
                : !clock.instant()
                                .isBefore(lastDay.plusDays(1)
                                        .atStartOfDay(definition.timeZone())
                                        .toInstant())
                        ? HomePlanState.PAST
                        : HomePlanState.RUNNING;
        return new HomePlanDTO(
                workspace,
                plan,
                state,
                next.map(OwnMentoringPlanDTO.OwnMilestoneDTO::milestone).orElse(null),
                next.map(step -> step.date()
                                .plusDays(1)
                                .atStartOfDay(definition.timeZone())
                                .toInstant())
                        .orElse(null));
    }

    private <T> List<T> collect(
            long accountId, List<HomeWorkspaceDTO> unavailable, Function<WorkspaceContext, List<T>> read) {
        var rows = new ArrayList<T>();
        for (var candidate : memberships.activeTeamWorkspaces(accountId)) {
            var active = memberships.activeTeamWorkspace(accountId, candidate.id());
            if (active.isEmpty()) continue;
            var workspace = active.orElseThrow();
            List<T> part;
            WorkspaceContextHolder.setContext(workspace);
            try {
                part = read.apply(workspace);
            } catch (AccessDeniedException refused) {
                continue;
            } catch (RuntimeException failure) {
                meters.counter("hephaestus.home.workspace.failures").increment();
                LoggerFactory.getLogger(HomeReads.class).warn("Could not read one workspace for Home");
                part = null;
            } finally {
                WorkspaceContextHolder.clearContext();
            }
            var current = memberships.activeTeamWorkspace(accountId, workspace.id());
            if (current.isEmpty()) continue;
            if (part != null) rows.addAll(part);
            else unavailable.add(ref(current.orElseThrow()));
        }
        return rows;
    }

    private static HomeWorkspaceDTO ref(WorkspaceContext workspace) {
        return new HomeWorkspaceDTO(workspace.slug(), workspace.displayName());
    }
}
