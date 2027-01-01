package de.tum.cit.aet.hephaestus.mentoring.together;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.connections.integrations.Observation;
import de.tum.cit.aet.hephaestus.connections.integrations.Observation.Observed;
import de.tum.cit.aet.hephaestus.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJob;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.reviews.review.AgreedMoment;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceMemberships;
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
    private final SessionMomentRepository moments;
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
            Observation.@Nullable Kind event) {
        long ws = receiver.workspaceId();
        owners.keepWorkspaceJob(ws);
        if (!workspaces.holdActive(ws)
                || (person != null && members.activeRole(ws, person).isEmpty()))
            throw new SecurityException("No access to the session");
        var row = AgreedMoment.session(
                ws,
                receiver.connectionId(),
                item,
                person,
                instruction,
                cause,
                due,
                event == null ? null : event.name());
        return moments.save(row).getId();
    }

    Set<String> matching(Observed source, long item) {
        var r = source.cause().receiver();
        return moments
                .matching(
                        r.workspaceId(),
                        r.connectionId(),
                        item,
                        source.event().kind().name())
                .stream()
                .map(UUID::toString)
                .collect(Collectors.toUnmodifiableSet());
    }

    void observed(Observed source, long item, UUID id) {
        var r = source.cause().receiver();
        var now = clock.instant();
        moments.lock(r.workspaceId(), id)
                .filter(m ->
                        Objects.equals(m.getItemId(), item) && Objects.equals(m.getConnectionId(), r.connectionId()))
                .filter(m -> m.observe(
                        source.cause().id(),
                        source.event().kind().name(),
                        source.cause().at(),
                        now))
                .ifPresent(this::wake);
    }

    @OrganizationJob
    @Scheduled(fixedDelay = 10000)
    @SchedulerLock(name = "session-moments", lockAtMostFor = "PT2M", lockAtLeastFor = "PT1S")
    @WorkspaceAgnostic("Only overdue workspaces are discovered globally. Each agreement belongs to one workspace")
    public void dispatch() {
        advance(clock.instant());
    }

    void advance(Instant now) {
        for (long workspace : moments.workspaces(now))
            OrganizationJobs.workspace(workspace).run(() -> advance(workspace, now));
    }

    private void advance(long workspace, Instant now) {
        List<UUID> due = Objects.requireNonNull(transactions.execute(status -> {
            owners.ofWorkspaceJob(workspace);
            return moments.due(workspace, now);
        }));
        for (UUID id : due)
            transactions.executeWithoutResult(status -> {
                owners.ofWorkspaceJob(workspace);
                if (workspaces.holdActive(workspace))
                    moments.lock(workspace, id).filter(m -> m.timeout(now)).ifPresent(this::wake);
            });
    }

    private void wake(AgreedMoment row) {
        long ws = row.getWorkspaceId();
        var who = row.getAccountId();
        if (who != null && members.activeRole(ws, who).isEmpty()) return;
        String address =
                who == null ? Sessions.shared(Objects.requireNonNull(row.getItemId())) : Sessions.personal(ws, who);
        events.publishEvent(new SessionWoken(
                UUID.fromString(Objects.requireNonNull(row.getStep())),
                ws,
                address,
                Objects.requireNonNull(row.getReachedBy()),
                clock.instant(),
                false));
        row.acknowledge();
    }
}
