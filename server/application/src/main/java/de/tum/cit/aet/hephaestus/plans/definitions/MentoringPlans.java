package de.tum.cit.aet.hephaestus.plans.definitions;

import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceLocks;
import de.tum.cit.aet.hephaestus.plans.definitions.MentoringPlanPerson.Role;
import de.tum.cit.aet.hephaestus.platform.audit.spi.AuditLog;
import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditEntityType;
import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditEntry;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.MentoringProblems;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashSet;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Predicate;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.server.ResponseStatusException;

/**
 * What the admins of a workspace do with its Mentoring Plans (ADR 0196). Nothing here writes to a person: a published
 * plan only becomes visible.
 *
 * <p>Each change takes its locks from the workspace over the people whom it adds to the plan. It names the revision that
 * the admin saw. Thus, of two changes at the same time one gets a conflict, and no change is lost.
 */
@Service
@ConditionalOnServerRole
@OwnerScope.StoredOwnerOperation
@RequiredArgsConstructor
@Transactional
class MentoringPlans {
    private static final int MOST_PLANS = 100;

    private final MentoringPlanRepository plans;
    private final MentoringPlanVersionRepository versions;
    private final MentoringPlanPersonRepository people;
    private final PlanDocuments documents;
    private final PlanCheck check;
    private final MentoringPlanReads reads;
    private final OwnerScope owners;
    private final WorkspaceLocks workspaceLocks;
    private final Removals removals;
    private final AuditLog audit;
    private final Clock clock;

    /** A new plan for the workspace. Only admins see it until one of them publishes it. */
    public MentoringPlanDTO create(long workspaceId, PlanDocument draft) {
        hold(workspaceId);
        if (plans.countByWorkspaceId(workspaceId) >= MOST_PLANS) {
            throw refused("This workspace has " + MOST_PLANS + " plans. Delete one before you create another.");
        }
        var plan = plans.save(new MentoringPlan(workspaceId, documents.write(draft), now()));
        audit.record(ConfigAuditEntry.created(
                ConfigAuditEntityType.MENTORING_PLAN, plan.getId(), workspaceId, snapshot(plan)));
        return reads.describe(plan);
    }

    /** Saves the draft, also with problems. People keep the published version. */
    public MentoringPlanDTO saveDraft(long workspaceId, UUID planId, long revision, PlanDocument draft) {
        var json = documents.write(draft);
        hold(workspaceId);
        return change(workspaceId, planId, revision, plan -> {
            if (documents.read(plan.getDraft()).equals(draft)) return false;
            plan.setDraft(json);
            return true;
        });
    }

    /**
     * Makes the draft the version that people see. A draft that the newest version already holds gets no new number: the
     * version becomes visible again.
     */
    public MentoringPlanDTO publish(long workspaceId, UUID planId, long revision, long admin) {
        hold(workspaceId);
        if (!removals.holdForAccount(admin, Removals.AccountWrite.RECORD)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Your account cannot publish a plan now.");
        }
        return change(workspaceId, planId, revision, plan -> {
            var draft = documents.read(plan.getDraft());
            var problems = check.problems(draft);
            if (!problems.isEmpty()) {
                throw refused("This draft still has problems. The first one: "
                        + problems.getFirst().message());
            }
            if (plan.getAudience() == PlanAudience.NAMED_PEOPLE
                    && named(plan, Role.AUDIENCE).isEmpty()) {
                throw refused("This plan is for named people, and it names nobody. Name at least one person first.");
            }
            var newest = versions.findFirstByWorkspaceIdAndIdPlanIdOrderByIdNumberDesc(workspaceId, planId)
                    .orElse(null);
            int number;
            if (newest != null && documents.read(newest.getDocument()).equals(draft)) {
                number = newest.getId().number();
            } else {
                number = newest == null ? 1 : newest.getId().number() + 1;
                versions.save(new MentoringPlanVersion(plan, number, now()));
            }
            if (Integer.valueOf(number).equals(plan.getPublishedVersion())) return false;
            plan.setPublishedVersion(number);
            replace(plan, Role.PUBLISHER, Set.of(admin), Set.of(admin));
            return true;
        });
    }

    /** People no longer see the plan. Publishing it again reverses this. */
    public MentoringPlanDTO withdraw(long workspaceId, UUID planId, long revision) {
        hold(workspaceId);
        return change(workspaceId, planId, revision, plan -> {
            if (plan.getPublishedVersion() == null) return false;
            plan.setPublishedVersion(null);
            return true;
        });
    }

    /** Changes at once who sees the plan, also while it is published. */
    public MentoringPlanDTO setAudience(
            long workspaceId, UUID planId, long revision, PlanAudience audience, Set<Long> accountIds) {
        hold(workspaceId);
        var admitted = admit(workspaceId, planId, Role.AUDIENCE, accountIds);
        return change(workspaceId, planId, revision, plan -> {
            if (audience == PlanAudience.WORKSPACE && !accountIds.isEmpty()) {
                throw refused("A plan for the whole workspace names nobody. Leave the list of people empty.");
            }
            if (audience == PlanAudience.NAMED_PEOPLE && accountIds.isEmpty() && plan.getPublishedVersion() != null) {
                throw refused("This plan is published. Name at least one person, or withdraw the plan first.");
            }
            boolean changed = replace(plan, Role.AUDIENCE, accountIds, admitted) || plan.getAudience() != audience;
            plan.setAudience(audience);
            return changed;
        });
    }

    /** Changes at once whom people can ask, also while the plan is published. */
    public MentoringPlanDTO setContact(long workspaceId, UUID planId, long revision, long accountId) {
        hold(workspaceId);
        var contact = Set.of(accountId);
        var admitted = admit(workspaceId, planId, Role.CONTACT, contact);
        return change(workspaceId, planId, revision, plan -> replace(plan, Role.CONTACT, contact, admitted));
    }

    /** Takes the contact off at once, also while the plan is published. */
    public MentoringPlanDTO removeContact(long workspaceId, UUID planId, long revision) {
        hold(workspaceId);
        return change(workspaceId, planId, revision, plan -> replace(plan, Role.CONTACT, Set.of(), Set.of()));
    }

    /** Deletes the plan with its versions and its names. */
    public void delete(long workspaceId, UUID planId, long revision) {
        hold(workspaceId);
        var plan = lock(workspaceId, planId, revision);
        audit.record(
                ConfigAuditEntry.deleted(ConfigAuditEntityType.MENTORING_PLAN, planId, workspaceId, snapshot(plan)));
        plans.delete(plan);
    }

    /** @param change says whether it changed anything. A change of nothing leaves the revision as it is. */
    private MentoringPlanDTO change(long workspaceId, UUID planId, long revision, Predicate<MentoringPlan> change) {
        var plan = lock(workspaceId, planId, revision);
        var before = snapshot(plan);
        if (change.test(plan)) {
            plan.changed(now());
            audit.record(ConfigAuditEntry.updated(
                    ConfigAuditEntityType.MENTORING_PLAN, planId, workspaceId, before, snapshot(plan)));
        }
        return reads.describe(plan);
    }

    private void hold(long workspaceId) {
        if (!workspaceLocks.holdActive(workspaceId)) throw MentoringPlanReads.notFound();
        owners.ofWorkspaceJob(workspaceId);
    }

    private MentoringPlan lock(long workspaceId, UUID planId, long revision) {
        var plan = plans.lock(workspaceId, planId).orElseThrow(MentoringPlanReads::notFound);
        if (plan.getRevision() != revision) throw changedSinceShown();
        return plan;
    }

    /**
     * Holds the accounts and the memberships of the people whom the plan does not name yet. Every refusal is the same, so
     * it tells nothing about an account. It holds everybody's keys before the first account row, as an erasure does, and
     * asks only whether the plan exists: an entity read here would hide a change that {@link #lock} waits for.
     */
    private Set<Long> admit(long workspaceId, UUID planId, Role role, Set<Long> wanted) {
        if (!plans.existsByWorkspaceIdAndId(workspaceId, planId)) throw MentoringPlanReads.notFound();
        var added = new TreeSet<>(wanted);
        added.removeAll(MentoringPlanReads.named(people.findOfPlan(workspaceId, planId), role));
        removals.holdAccountsBeforeAdmission(added);
        for (long account : added) {
            if (!holdAccount(role, account) || !workspaceLocks.holdMember(workspaceId, account)) {
                throw refused(
                        role == Role.CONTACT
                                ? "Choose a member of this workspace who has signed in to Hephaestus."
                                : "Name only people who are members of this workspace now.");
            }
        }
        return added;
    }

    /** A person can be in the audience before they sign in for the first time. A contact must be able to say no. */
    private boolean holdAccount(Role role, long account) {
        return removals.holdForAccount(account, Removals.AccountWrite.RECORD)
                || (role == Role.AUDIENCE && removals.holdForAccount(account, Removals.AccountWrite.CONTENT));
    }

    /** Writes only the difference, so it never brings back somebody who left or was erased since {@link #admit}. */
    private boolean replace(MentoringPlan plan, Role role, Set<Long> wanted, Set<Long> admitted) {
        var added = new HashSet<>(wanted);
        added.removeAll(named(plan, role));
        if (!admitted.containsAll(added)) throw changedSinceShown();
        int removed = people.deleteAllBut(plan.getWorkspaceId(), plan.getId(), role.name(), array(wanted));
        int inserted = added.isEmpty()
                ? 0
                : people.insert(plan.getWorkspaceId(), plan.getId(), role.name(), array(added), now());
        return removed + inserted > 0;
    }

    private Set<Long> named(MentoringPlan plan, Role role) {
        return MentoringPlanReads.named(people.findOfPlan(plan.getWorkspaceId(), plan.getId()), role);
    }

    private static Long[] array(Set<Long> accountIds) {
        return accountIds.toArray(Long[]::new);
    }

    private PlanAuditSnapshot snapshot(MentoringPlan plan) {
        var rows = people.findOfPlan(plan.getWorkspaceId(), plan.getId());
        return new PlanAuditSnapshot(
                documents.read(plan.getDraft()).name(),
                plan.getRevision(),
                plan.getAudience(),
                MentoringPlanReads.named(rows, Role.AUDIENCE).size(),
                !MentoringPlanReads.named(rows, Role.CONTACT).isEmpty(),
                plan.getPublishedVersion());
    }

    /** As the database stores it, so an answer shows the same time as a later read. */
    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }

    private static ErrorResponseException changedSinceShown() {
        return new ErrorResponseException(HttpStatus.CONFLICT, MentoringProblems.changedSinceShown("plan"), null);
    }

    private static ResponseStatusException refused(String reason) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, reason);
    }
}
