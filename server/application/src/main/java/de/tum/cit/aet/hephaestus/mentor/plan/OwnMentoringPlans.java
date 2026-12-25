package de.tum.cit.aet.hephaestus.mentor.plan;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountSummaryQuery;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.mentor.plan.MentoringPlanPerson.Role;
import de.tum.cit.aet.hephaestus.mentor.plan.MentoringPlanPersonRepository.Named;
import de.tum.cit.aet.hephaestus.mentor.plan.OwnMentoringPlanDTO.OwnDateDTO;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceJoinDate;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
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
 * What a member of a workspace sees of its Mentoring Plans: the published ones that are for them or that name them as the
 * contact. No answer says that a plan is for named people. A plan that is not for the member reads as one that does not
 * exist.
 */
@Service
@ConditionalOnServerRole
@OwnerScope.StoredOwnerOperation
@RequiredArgsConstructor
@Transactional
class OwnMentoringPlans {
    private final MentoringPlanRepository plans;
    private final MentoringPlanVersionRepository versions;
    private final MentoringPlanPersonRepository people;
    private final PlanDocuments documents;
    private final AccountSummaryQuery accounts;
    private final OwnerScope owners;
    private final WorkspaceLocks workspaceLocks;
    private final WorkspaceJoinDate joinDate;
    private final Clock clock;

    /** The plans by their start, their name and their ID. The order depends on nothing that a member does not see. */
    @Transactional(readOnly = true)
    public List<OwnMentoringPlanDTO> list(long workspaceId, long accountId) {
        return visible(workspaceId, accountId);
    }

    /**
     * One of the plans that {@link #list} gives. It does the same work for a plan that the member may not see and for one
     * that is absent.
     */
    @Transactional(readOnly = true)
    public OwnMentoringPlanDTO get(long workspaceId, UUID planId, long accountId) {
        return visible(workspaceId, accountId).stream()
                .filter(own -> own.id().equals(planId))
                .findFirst()
                .orElseThrow(OwnMentoringPlans::notFound);
    }

    private List<OwnMentoringPlanDTO> visible(long workspaceId, long accountId) {
        Instant joinedAt = joinDate.joinedAt(workspaceId, accountId).orElseThrow(OwnMentoringPlans::notFound);
        owners.ofWorkspaceJob(workspaceId);
        var named = people.findForMember(workspaceId, accountId);
        var contacts = named.stream().filter(row -> row.role() == Role.CONTACT).toList();
        var accountsById =
                accounts.findAllByIds(contacts.stream().map(Named::accountId).collect(Collectors.toSet()));
        var visible = versions.findVisible(workspaceId).stream()
                .filter(plan -> plan.audience() == PlanAudience.WORKSPACE
                        || named.stream()
                                .anyMatch(row -> row.accountId() == accountId
                                        && row.planId().equals(plan.planId())))
                .toList();
        return visible.stream()
                .map(plan -> describe(
                        plan.planId(),
                        documents.read(plan.document()),
                        joinedAt,
                        accountId,
                        contacts.stream()
                                .filter(row -> row.planId().equals(plan.planId()))
                                .map(row -> accountsById.get(row.accountId()))
                                .filter(Objects::nonNull)
                                .findFirst()
                                .orElse(null)))
                .sorted(Comparator.comparing(
                                (OwnMentoringPlanDTO own) -> own.plan().startsOn())
                        .thenComparing(own -> own.plan().name())
                        .thenComparing(OwnMentoringPlanDTO::id))
                .toList();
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
                .ifPresent(plan -> plan.changed(clock.instant().truncatedTo(ChronoUnit.MICROS)));
    }

    private static OwnMentoringPlanDTO describe(
            UUID id,
            PlanDocument plan,
            Instant joinedAt,
            long accountId,
            AccountSummaryQuery.@Nullable AccountSummary contact) {
        var person = new PersonPlan(joinedAt.atZone(plan.timeZone()).toLocalDate(), false, Map.of());
        return new OwnMentoringPlanDTO(
                id,
                plan,
                plan.milestones().stream()
                        .map(milestone ->
                                new OwnDateDTO(milestone.key(), PlanSchedule.dateOf(plan, person, milestone.key())))
                        .toList(),
                contact == null ? null : contact.displayName(),
                contact != null && contact.id() == accountId);
    }

    private static ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "This plan does not exist.");
    }
}
