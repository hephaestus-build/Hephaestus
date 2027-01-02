package de.tum.cit.aet.hephaestus.mentoring.conversations.together;

import de.tum.cit.aet.hephaestus.context.connections.integrations.EventType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Observation.Observed;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.mentoring.conversations.telemetry.MentoringLog;
import de.tum.cit.aet.hephaestus.mentoring.conversations.telemetry.ScheduledStep;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceLocks;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceMemberships;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJob;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.SessionTimers;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/** A session keeps its instruction. The agreement stores only its ID and the two ways it can be reached. */
@Component
@ConditionalOnServerRole
@OwnerScope.StoredOwnerOperation
@RequiredArgsConstructor
public class SessionMoments {
    private static final MentoringLog LOG = MentoringLog.of(SessionMoments.class);

    private final SessionTimers moments;
    private final ApplicationEventPublisher events;
    private final TransactionTemplate transactions;
    private final WorkspaceLocks workspaces;
    private final WorkspaceMemberships members;
    private final OwnerScope owners;
    private final Clock clock;

    @Transactional
    public UUID agree(
            Receiver receiver,
            long item,
            @Nullable Long person,
            UUID instruction,
            String cause,
            Instant due,
            @Nullable EventType event) {
        long ws = receiver.workspaceId();
        owners.keepWorkspaceJob(ws);
        if (!workspaces.holdActive(ws)
                || (person != null && members.activeRole(ws, person).isEmpty()))
            throw new SecurityException("No access to the session");
        return moments.agree(
                ws,
                receiver.connectionId(),
                item,
                person,
                instruction,
                cause,
                due,
                event == null ? null : event.wire());
    }

    Set<String> matching(Observed source, long item) {
        var r = source.cause().receiver();
        return moments
                .matching(
                        r.workspaceId(),
                        r.connectionId(),
                        item,
                        source.event().type().wire())
                .stream()
                .map(UUID::toString)
                .collect(Collectors.toUnmodifiableSet());
    }

    void observed(Observed source, long item, UUID id) {
        var r = source.cause().receiver();
        var now = clock.instant();
        moments.observe(
                r.workspaceId(),
                id,
                r.connectionId(),
                item,
                source.cause().id(),
                source.event().type().wire(),
                source.cause().at(),
                now,
                this::wake);
    }

    @OrganizationJob
    @Scheduled(fixedDelay = 10000)
    @SchedulerLock(name = "session-moments", lockAtMostFor = "PT2M", lockAtLeastFor = "PT1S")
    @WorkspaceAgnostic("Only overdue workspaces are discovered globally. Each agreement belongs to one workspace")
    public void dispatch() {
        advance(clock.instant());
    }

    @WorkspaceAgnostic("Only overdue workspaces are discovered globally. Each agreement belongs to one workspace")
    void advance(Instant now) {
        for (long workspace : moments.workspaces(now))
            ScheduledStep.run(
                    LOG, workspace, () -> OrganizationJobs.workspace(workspace).run(() -> advance(workspace, now)));
    }

    private void advance(long workspace, Instant now) {
        List<UUID> due = Objects.requireNonNull(transactions.execute(status -> {
            owners.ofWorkspaceJob(workspace);
            return moments.due(workspace, now);
        }));
        for (UUID id : due)
            ScheduledStep.run(
                    LOG,
                    workspace,
                    () -> transactions.executeWithoutResult(status -> {
                        owners.ofWorkspaceJob(workspace);
                        if (workspaces.holdActive(workspace)) moments.timeout(workspace, id, now, this::wake);
                    }));
    }

    private boolean wake(SessionTimers.Wake wake) {
        long ws = wake.workspaceId();
        var who = wake.account();
        if (who != null && members.activeRole(ws, who).isEmpty()) return false;
        String address = who == null ? Sessions.shared(wake.item()) : Sessions.personal(ws, who);
        events.publishEvent(new SessionWoken(wake.instruction(), ws, address, wake.reason(), clock.instant(), null));
        return true;
    }
}
