package de.tum.cit.aet.hephaestus.mentor.plan;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountSummaryQuery;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.mentor.plan.MentoringPlanPerson.Role;
import de.tum.cit.aet.hephaestus.mentor.plan.MentoringPlanPersonMilestoneRepository.Changed;
import de.tum.cit.aet.hephaestus.mentor.plan.MentoringPlanPersonMilestoneRepository.Seen;
import de.tum.cit.aet.hephaestus.mentor.plan.OwnMentoringPlanDTO.OwnMilestoneDTO;
import de.tum.cit.aet.hephaestus.mentor.plan.PersonPlan.OwnMilestone;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceJoinDate;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * What a member of a workspace sees of its Mentoring Plans, and what they change for themself. They see the published
 * plans that are for them or that name them as the contact: the database function {@code own_mentoring_plans} decides it.
 * The answer says whether the plan is for this reader and names no other member of the audience. A plan that is not for the member reads as one that does not exist.
 */
@Service
@ConditionalOnServerRole
@OwnerScope.StoredOwnerOperation
@RequiredArgsConstructor
@Transactional
class OwnMentoringPlans {
    private final MentoringPlanRepository plans;
    private final MentoringPlanPersonRepository people;
    private final MentoringPlanPersonMilestoneRepository changes;
    private final PlanDocuments documents;
    private final AccountSummaryQuery accounts;
    private final Removals removals;
    private final OwnerScope owners;
    private final WorkspaceLocks workspaceLocks;
    private final WorkspaceJoinDate joinDate;
    private final Clock clock;

    @Transactional(readOnly = true)
    public boolean hasNew(long workspaceId, long accountId) {
        owners.ofJob(accountId);
        return changes.findSeen(workspaceId, null).stream().anyMatch(Seen::homeNew);
    }

    /** The plans by their start, their name and their ID. The order depends on nothing that a member does not see. */
    @Transactional(readOnly = true)
    public List<OwnMentoringPlanDTO> list(long workspaceId, long accountId) {
        return seen(workspaceId, accountId);
    }

    /**
     * One of the plans that {@link #list} gives. It does the same work for a plan that the member may not see and for one
     * that is absent.
     */
    @Transactional(readOnly = true)
    public OwnMentoringPlanDTO get(long workspaceId, UUID planId, long accountId) {
        return seen(workspaceId, accountId).stream()
                .filter(own -> own.id().equals(planId))
                .findFirst()
                .orElseThrow(OwnMentoringPlans::notFound);
    }

    /**
     * Replaces what the member says about one milestone. An open milestone without later days is as in the plan, so it
     * keeps no row: this is how a member takes a change back. A repeat changes nothing.
     */
    public OwnMentoringPlanDTO setMilestone(
            long workspaceId, UUID planId, String milestone, long accountId, OwnMilestoneStatus status, int daysLater) {
        var seen = requireMilestone(workspaceId, planId, milestone, accountId);
        if (status == OwnMilestoneStatus.OPEN && daysLater == 0) {
            changes.delete(workspaceId, accountId, planId, milestone);
        } else {
            changes.save(
                    accountId,
                    new Changed(
                            workspaceId,
                            planId,
                            milestone,
                            daysLater,
                            status == OwnMilestoneStatus.LEFT_OUT,
                            status == OwnMilestoneStatus.DONE ? now() : null));
        }
        return describe(workspaceId, accountId, seen).getFirst();
    }

    public void markSeen(long workspaceId, UUID planId, int version, long accountId) {
        owners.ofJob(accountId);
        if (!workspaceLocks.holdActive(workspaceId)) return;
        if (!removals.holdForAccount(accountId, Removals.AccountWrite.RECORD)) return;
        changes.markSeen(workspaceId, accountId, planId, version);
    }

    public OwnMentoringPlanDTO markDone(
            long workspaceId, UUID planId, String milestone, long accountId, @Nullable Instant doneAt) {
        var seen = requireMilestone(workspaceId, planId, milestone, accountId);
        if (doneAt == null) {
            changes.markDone(
                    workspaceId, accountId, planId, milestone, clock.instant().truncatedTo(ChronoUnit.MILLIS));
        } else if (changes.clearDone(workspaceId, accountId, planId, milestone, doneAt) == 0) {
            changes.undoDoneWithMovedDate(workspaceId, accountId, planId, milestone, doneAt);
        }
        return describe(workspaceId, accountId, seen).getFirst();
    }

    private List<Seen> requireMilestone(long workspaceId, UUID planId, String milestone, long accountId) {
        owners.ofJob(accountId);
        if (!workspaceLocks.holdActive(workspaceId)) throw notFound();
        if (!removals.holdForAccount(accountId, Removals.AccountWrite.RECORD)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Your account cannot change a plan now.");
        }
        var seen = changes.findSeen(workspaceId, planId).stream()
                .filter(plan -> plan.planId().equals(planId))
                .toList();
        if (seen.isEmpty() || !seen.getFirst().inAudience()) throw notFound();
        if (documents.read(seen.getFirst().document()).milestones().stream()
                .noneMatch(candidate -> candidate.key().equals(milestone))) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "This plan has no such milestone.");
        }
        return seen;
    }

    /**
     * Takes the member's own name off the plan as its contact, whatever state the plan is in. Without such a name it
     * changes nothing and gives the same answer. The next change by an admin who still saw the name gets a conflict.
     */
    public void removeOwnContact(long workspaceId, UUID planId, long accountId) {
        if (!workspaceLocks.holdActive(workspaceId)) throw notFound();
        owners.ofWorkspaceJob(workspaceId);
        plans.lock(workspaceId, planId)
                .filter(plan -> people.deleteOne(workspaceId, planId, Role.CONTACT, accountId) > 0)
                .ifPresent(plan -> plan.changed(now()));
    }

    private List<OwnMentoringPlanDTO> seen(long workspaceId, long accountId) {
        owners.ofJob(accountId);
        return describe(workspaceId, accountId, changes.findSeen(workspaceId, null));
    }

    private List<OwnMentoringPlanDTO> describe(long workspaceId, long accountId, List<Seen> seen) {
        Instant joinedAt = joinDate.joinedAt(workspaceId, accountId).orElseThrow(OwnMentoringPlans::notFound);
        var own = new HashMap<UUID, Map<String, OwnMilestone>>();
        for (var change : changes.findOwn(workspaceId, accountId)) {
            own.computeIfAbsent(change.planId(), plan -> new HashMap<>())
                    .put(change.milestone(), new OwnMilestone(change.daysLater(), change.leftOut(), change.doneAt()));
        }
        var contacts = accounts.findAllByIds(
                seen.stream().map(Seen::contactId).filter(Objects::nonNull).collect(Collectors.toSet()));
        return seen.stream()
                .map(plan -> describe(
                        plan,
                        documents.read(plan.document()),
                        joinedAt,
                        own.getOrDefault(plan.planId(), Map.of()),
                        accountId,
                        plan.contactId() == null ? null : contacts.get(plan.contactId())))
                .sorted(Comparator.comparing(
                                (OwnMentoringPlanDTO plan) -> plan.plan().startsOn())
                        .thenComparing(plan -> plan.plan().name())
                        .thenComparing(OwnMentoringPlanDTO::id))
                .toList();
    }

    private static OwnMentoringPlanDTO describe(
            Seen publication,
            PlanDocument plan,
            Instant joinedAt,
            Map<String, OwnMilestone> own,
            long accountId,
            AccountSummaryQuery.@Nullable AccountSummary contact) {
        var person = new PersonPlan(joinedAt.atZone(plan.timeZone()).toLocalDate(), false, own);
        return new OwnMentoringPlanDTO(
                publication.planId(),
                plan,
                (publication.inAudience() ? plan.milestones() : List.<PlanDocument.Milestone>of())
                        .stream()
                                .map(milestone -> describe(
                                        milestone.key(),
                                        PlanSchedule.dateOf(plan, person, milestone.key()),
                                        person.milestone(milestone.key())))
                                .toList(),
                contact == null ? null : contact.displayName(),
                contact != null && contact.id() == accountId,
                publication.inAudience(),
                publication.version(),
                publication.homeNew());
    }

    private static OwnMilestoneDTO describe(String key, LocalDate date, OwnMilestone own) {
        return new OwnMilestoneDTO(
                key,
                date.minusDays(own.daysLater()),
                date,
                own.daysLater(),
                own.doneAt() != null
                        ? OwnMilestoneStatus.DONE
                        : own.leftOut() ? OwnMilestoneStatus.LEFT_OUT : OwnMilestoneStatus.OPEN,
                own.doneAt());
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }

    private static ResponseStatusException notFound() {
        return MentoringPlanReads.notFound();
    }
}
