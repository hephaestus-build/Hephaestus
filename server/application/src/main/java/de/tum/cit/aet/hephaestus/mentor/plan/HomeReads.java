package de.tum.cit.aet.hephaestus.mentor.plan;

import de.tum.cit.aet.hephaestus.mentor.feedback.page.HomeFeedbackSearch;
import de.tum.cit.aet.hephaestus.mentor.feedback.page.HomeFeedbackSearch.HomeFeedbackSummaryDTO;
import de.tum.cit.aet.hephaestus.mentor.feedback.page.PracticePageFeedbackService;
import de.tum.cit.aet.hephaestus.mentor.feedback.page.PracticePageFeedbackService.HomeFeedbackPreviewDTO;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import de.tum.cit.aet.hephaestus.platform.web.TimeUuidCursor;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContextHolder;
import de.tum.cit.aet.hephaestus.workspaces.spi.MemberWorkspaces;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.Supplier;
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

    record HomeFeedbackScopeDTO(
            @NonNull HomeWorkspaceDTO workspace, @NonNull HomeFeedbackSummaryDTO summary) {}

    private record WorkspacePage(HomeWorkspaceDTO workspace, PracticePageFeedbackService.HomePage page) {}

    record HomeFeedbackListDTO(
            @NonNull List<HomeFeedbackScopeDTO> scopes,
            @NonNull CursorPageDTO<HomeFeedbackDTO> page,
            @NonNull List<HomeWorkspaceDTO> unavailable) {}

    record HomePlansDTO(
            @NonNull List<HomePlanDTO> plans, @NonNull List<HomeWorkspaceDTO> unavailable) {}

    HomeFeedbackListDTO feedback(
            long accountId, @Nullable String cursor, int requestedSize, HomeFeedbackSearch search) {
        int size = Math.clamp(requestedSize, 1, 100);
        var before = TimeUuidCursor.decode(cursor);
        var unavailable = new ArrayList<HomeWorkspaceDTO>();
        var pages = collect(
                accountId,
                unavailable,
                (workspace, failed) -> List.of(new WorkspacePage(
                        ref(workspace),
                        feedback.homePage(workspace.id(), workspace.slug(), accountId, before, size + 1, search))));
        var scopes = new ArrayList<HomeFeedbackScopeDTO>();
        var rows = new ArrayList<HomeFeedbackDTO>();
        for (var entry : pages) {
            var summary = entry.page().summary();
            if (summary != null) scopes.add(new HomeFeedbackScopeDTO(entry.workspace(), summary));
            entry.page().cards().forEach(card -> rows.add(new HomeFeedbackDTO(entry.workspace(), card)));
        }
        rows.sort(Comparator.comparing((HomeFeedbackDTO row) -> row.feedback().preparedAt())
                .thenComparing(row -> row.feedback().id().toString())
                .reversed());
        var content = rows.stream().limit(size).toList();
        String next = null;
        if (rows.size() > size) {
            var last = content.getLast().feedback();
            next = new TimeUuidCursor(last.preparedAt(), last.id()).encode();
        }
        return new HomeFeedbackListDTO(scopes, new CursorPageDTO<>(content, next), unavailable);
    }

    HomePlansDTO plans(long accountId) {
        var unavailable = new ArrayList<HomeWorkspaceDTO>();
        var rows = collect(
                accountId,
                unavailable,
                (workspace, failed) -> plans.list(workspace.id(), accountId).stream()
                        .map(plan -> describe(ref(workspace), plan))
                        .toList());
        rows.sort(Comparator.comparing(HomePlanDTO::nextDueAt, Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(row -> row.plan().plan().name()));
        return new HomePlansDTO(rows, unavailable);
    }

    record HomeActivity(boolean hasNew, List<HomeWorkspaceDTO> unavailable) {}

    HomeActivity activity(long accountId) {
        Set<Long> failed = new HashSet<>();
        for (var workspace : memberships.activeTeamWorkspaces(accountId)) {
            boolean hasNew = inWorkspace(
                    workspace,
                    () -> read(workspace, failed, () -> feedback.hasNew(workspace.id(), accountId), false)
                            || read(workspace, failed, () -> plans.hasNew(workspace.id(), accountId), false));
            if (hasNew) {
                var active = memberships.activeTeamWorkspaces(accountId);
                if (active.stream().anyMatch(current -> current.id().equals(workspace.id()))) {
                    return new HomeActivity(true, unavailable(active, failed));
                }
            }
        }
        return new HomeActivity(
                false, failed.isEmpty() ? List.of() : unavailable(memberships.activeTeamWorkspaces(accountId), failed));
    }

    private static List<HomeWorkspaceDTO> unavailable(List<WorkspaceContext> active, Set<Long> failed) {
        return active.stream()
                .filter(workspace -> failed.contains(workspace.id()))
                .map(HomeReads::ref)
                .toList();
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
        var state = plan.inAudience() && next.isEmpty()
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
            long accountId, List<HomeWorkspaceDTO> unavailable, BiFunction<WorkspaceContext, Set<Long>, List<T>> load) {
        Map<Long, List<T>> parts = new LinkedHashMap<>();
        Set<Long> failed = new HashSet<>();
        for (var workspace : memberships.activeTeamWorkspaces(accountId)) {
            parts.put(
                    workspace.id(),
                    inWorkspace(
                            workspace, () -> read(workspace, failed, () -> load.apply(workspace, failed), List.of())));
        }
        var rows = new ArrayList<T>();
        for (var current : memberships.activeTeamWorkspaces(accountId)) {
            rows.addAll(parts.getOrDefault(current.id(), List.of()));
            if (failed.contains(current.id())) unavailable.add(ref(current));
        }
        return rows;
    }

    private static <T> T inWorkspace(WorkspaceContext workspace, Supplier<T> read) {
        WorkspaceContextHolder.setContext(workspace);
        try {
            return read.get();
        } finally {
            WorkspaceContextHolder.clearContext();
        }
    }

    private <T> T read(WorkspaceContext workspace, Set<Long> failed, Supplier<T> load, T empty) {
        try {
            return load.get();
        } catch (AccessDeniedException refused) {
            return empty;
        } catch (RuntimeException failure) {
            if (failed.add(workspace.id()))
                meters.counter("hephaestus.home.workspace.failures").increment();
            LoggerFactory.getLogger(HomeReads.class)
                    .warn(
                            "Could not read workspace {} for Home ({})",
                            workspace.id(),
                            failure.getClass().getSimpleName());
            return empty;
        }
    }

    private static HomeWorkspaceDTO ref(WorkspaceContext workspace) {
        return new HomeWorkspaceDTO(workspace.slug(), workspace.displayName());
    }
}
