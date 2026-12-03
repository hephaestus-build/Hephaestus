package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.core.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorAttempt.WorkClass;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewScope;
import de.tum.cit.aet.hephaestus.practices.spi.TeamFeedbackPort;
import de.tum.cit.aet.hephaestus.workspace.spi.WorkspaceLocks;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Leases a project team's attempts and ends its overdue requests, as {@link MentorAttempts} does a person's (RV3 § 4,
 * the team table). Every method binds the team and never an account, so no member's personal row opens. Nothing here
 * calls a model or a provider, and nothing reads content.
 *
 * <p>Lock order: the workspace row shared, the copy fence shared, the team's owner row, then for a review the review
 * row for its key, the request and its attempts. An ending then takes the team, the team feedback and the thread last.
 * The workspace comes first because its purge locks it before every other row. The purge then locks the mentor rows
 * before the reviews, the reverse of this order, but this work never runs beside it: the purge holds the workspace row.
 * A claim and the control pass never wait: each of these is a try-lock, and a held one leaves its work to the next
 * pass.
 */
@Component
@ConditionalOnServerRole
@OwnerScope.StoredOwnerOperation
@RequiredArgsConstructor
public class MentorTeamAttempts {
    private final MentorTeamAttemptRepository attempts;
    private final WorkspaceLocks workspaces;
    private final PersonDataCopyFence copies;
    private final OwnerScope owners;
    private final TeamFeedbackPort feedback;
    private final TeamReviewEndings endings;

    /**
     * The project teams after {@code after}, by workspace and then team, with a sealed review that waits for intake or
     * a live request. Each team's work then runs in its own transaction, bound to that team.
     */
    public List<ReviewScope.Team> teams(ReviewScope.@Nullable Team after, int limit) {
        long workspace = after == null ? Long.MIN_VALUE : after.workspaceId();
        UUID team = after == null ? new UUID(0, 0) : after.teamId();
        return attempts.teams(workspace, team, limit).stream()
                .map(row -> new ReviewScope.Team(row.getWorkspace(), row.getTeam()))
                .toList();
    }

    /**
     * Leases up to {@code limit} due attempts of the class for one team, with the per-account limits per team: two
     * leases, of which background work holds at most one. A claim never waits. It also ends the team's attempts that a
     * newer version replaced, unless a lease still holds them.
     */
    @Transactional
    public List<TeamAttemptLease> claim(ReviewScope.Team team, WorkClass workClass, int limit, Duration lease) {
        // A lease that is already over would spend one of the attempt's claims on nothing.
        if (!lease.isPositive()) throw new IllegalArgumentException("A lease must last: " + lease);
        if (limit <= 0 || !held(team)) return List.of();
        long workspace = team.workspaceId();
        UUID id = team.teamId();
        if (attempts.lockOwnerOrSkip(workspace, id).isEmpty()) return List.of();
        var live = attempts.liveLeases(workspace, id);
        long room = Math.min(limit, MentorAttempts.OWNER_LEASES - live.getTotal());
        if (workClass == WorkClass.BACKGROUND)
            room = Math.min(room, MentorAttempts.OWNER_BACKGROUND - live.getBackground());
        var leases = new ArrayList<TeamAttemptLease>();
        // A few more candidates than room, so a skipped row does not leave a lease unclaimed this pass.
        var candidates = room <= 0
                ? List.<MentorAttemptRepository.Due>of()
                : attempts.due(workspace, id, workClass.name(), MentorAttempt.MAX_CLAIMS, (int) room * 2);
        for (var due : candidates) {
            if (leases.size() == room) break;
            if (attempts.lockLiveRequestOrSkip(workspace, id, due.getRequest(), due.getVersion())
                    .isEmpty()) continue;
            UUID token = UUID.randomUUID();
            var leased = attempts.leaseOrSkip(
                    workspace, id, due.getAttempt(), token, seconds(lease), MentorAttempt.MAX_CLAIMS);
            if (leased.isEmpty()) continue;
            var _ = attempts.markRunning(workspace, id, due.getRequest());
            leases.add(new TeamAttemptLease(
                    team,
                    due.getAttempt(),
                    due.getRequest(),
                    due.getVersion(),
                    workClass,
                    leased.get().getEpoch(),
                    token,
                    leased.get().getLeasedUntil()));
        }
        // After the request locks above, so the claim keeps the request before the attempt.
        var _ = attempts.endStaleOrSkip(workspace, id);
        return leases;
    }

    /**
     * Extends a lease that still runs while its request is live at its version; false when the holder lost it. A renew
     * holds a lease that is running, so it waits for the workspace row rather than lose the lease to a settings change.
     * It holds the attempt before the update reads the time, so a lease that lapsed while the lock waited is not
     * extended.
     */
    @Transactional
    public boolean renew(TeamAttemptLease lease, Duration duration) {
        var team = lease.team();
        if (!workspaces.holdActive(team.workspaceId())) return false;
        owners.ofTeamJob(team.workspaceId(), team.teamId());
        if (attempts.shareLiveRequest(team.workspaceId(), team.teamId(), lease.requestId(), lease.requestVersion())
                        .isEmpty()
                || attempts.lockHeldLease(
                                team.workspaceId(),
                                team.teamId(),
                                lease.attemptId(),
                                lease.leaseEpoch(),
                                lease.leaseToken())
                        .isEmpty()) return false;
        return attempts.renew(
                        team.workspaceId(),
                        team.teamId(),
                        lease.attemptId(),
                        lease.leaseEpoch(),
                        lease.leaseToken(),
                        seconds(duration))
                == 1;
    }

    /**
     * The control pass over one team's live requests of one kind (R2 § 2.2), with the personal precedence: a request
     * whose deadline passed expires; one whose current attempt ran out of work time, or out of claims after its lease
     * lapsed, fails. Its attempts end first, and the request settles only once none is left. A review request records
     * its team post as not run, and its ending as withheld with the request's reason, in the same transaction. The
     * candidate read takes no lock, so the pass reads each request's rule again after it holds the request, and that
     * read decides.
     *
     * @throws TeamReviewEndings.Busy when an ending finds its team or thread held; nothing of this pass commits
     */
    @Transactional
    public int control(ReviewScope.Team team, MentorRequest.Kind kind, int limit) {
        if (limit <= 0 || !held(team)) return 0;
        long workspace = team.workspaceId();
        UUID id = team.teamId();
        if (attempts.lockOwnerOrSkip(workspace, id).isEmpty()) return 0;
        int settled = 0;
        for (var candidate : attempts.overdue(workspace, id, kind.name(), MentorAttempt.MAX_CLAIMS, limit)) {
            UUID request = candidate.getRequest();
            @Nullable UUID review = candidate.getReview();
            if (review != null && !feedback.tryHoldReview(workspace, review)) continue;
            if (attempts.lockLiveOrSkip(workspace, id, request).isEmpty()) continue;
            var overdue = attempts.overdueHeld(workspace, id, request, MentorAttempt.MAX_CLAIMS);
            if (overdue.isEmpty()) continue;
            var reason = MentorRequest.EndReason.valueOf(overdue.get().getReason());
            var end = switch (reason) {
                case DEADLINE_PASSED -> MentorAttempt.EndReason.REQUEST_EXPIRED;
                case TIMED_OUT -> MentorAttempt.EndReason.TIMED_OUT;
                case ATTEMPTS_EXHAUSTED -> MentorAttempt.EndReason.ATTEMPTS_EXHAUSTED;
                default -> throw new IllegalStateException("The control pass never ends a request as " + reason);
            };
            int live = attempts.liveAttempts(workspace, id, request);
            if (attempts.endLiveOrSkip(workspace, id, request, end.name()) < live) continue;
            var state = reason == MentorRequest.EndReason.DEADLINE_PASSED
                    ? MentorRequest.State.EXPIRED
                    : MentorRequest.State.FAILED;
            settled += attempts.settle(workspace, id, request, state.name(), reason.name());
            if (review != null) endings.withheldWithoutWaiting(team, review, request, reason);
        }
        return settled;
    }

    /** The workspace and the copy fence, shared and without waiting, then the team's binding. */
    private boolean held(ReviewScope.Team team) {
        if (workspaces.tryHold(team.workspaceId()) != WorkspaceLocks.Hold.ACTIVE || !copies.tryHoldForCapture())
            return false;
        owners.ofTeamJob(team.workspaceId(), team.teamId());
        return true;
    }

    private static double seconds(Duration duration) {
        return duration.toMillis() / 1000.0;
    }
}
