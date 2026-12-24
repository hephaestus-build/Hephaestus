package de.tum.cit.aet.hephaestus.mentor.plan;

import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditEntityType;
import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditEntry;
import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditPort;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountSummaryQuery;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataWriteFence;
import de.tum.cit.aet.hephaestus.mentor.plan.MentoringPlanDTO.PlanPersonDTO;
import de.tum.cit.aet.hephaestus.mentor.plan.MentoringPlanPerson.Role;
import de.tum.cit.aet.hephaestus.mentor.plan.MentoringPlanPersonRepository.Named;
import de.tum.cit.aet.hephaestus.platform.errors.MentoringProblems;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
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
    private final AccountSummaryQuery accounts;
    private final OwnerScope owners;
    private final WorkspaceLocks workspaceLocks;
    private final PersonDataWriteFence personData;
    private final ConfigAuditPort audit;
    private final Clock clock;

    /** The plans, the one changed last first. */
    @Transactional(readOnly = true)
    public List<MentoringPlanSummaryDTO> list(long workspaceId) {
        owners.ofWorkspaceJob(workspaceId);
        var publishedOnce = Set.copyOf(versions.findPlansWithAVersion(workspaceId));
        return plans.findByWorkspaceIdOrderByUpdatedAtDescIdAsc(workspaceId).stream()
                .map(plan -> new MentoringPlanSummaryDTO(
                        plan.getId(),
                        documents.read(plan.getDraft()).name(),
                        status(plan, publishedOnce.contains(plan.getId())),
                        plan.getAudience(),
                        plan.getUpdatedAt()))
                .toList();
    }

    @Transactional(readOnly = true)
    public MentoringPlanDTO get(long workspaceId, UUID planId) {
        return describe(find(workspaceId, planId));
    }

    @Transactional(readOnly = true)
    public MentoringPlanPreviewDTO preview(long workspaceId, UUID planId) {
        var plan = find(workspaceId, planId);
        var draft = documents.read(plan.getDraft());
        var problems = check.problems(draft);
        return new MentoringPlanPreviewDTO(
                plan.getRevision(), problems, problems.isEmpty() ? PlanPreview.of(draft) : List.of());
    }

    /** The published versions, the newest first. */
    @Transactional(readOnly = true)
    public List<MentoringPlanVersionSummaryDTO> versions(long workspaceId, UUID planId) {
        find(workspaceId, planId);
        return versions.findPublished(workspaceId, planId).stream()
                .map(version -> new MentoringPlanVersionSummaryDTO(version.number(), version.publishedAt()))
                .toList();
    }

    @Transactional(readOnly = true)
    public MentoringPlanVersionDTO version(long workspaceId, UUID planId, int number) {
        owners.ofWorkspaceJob(workspaceId);
        return versions.findByWorkspaceIdAndIdPlanIdAndIdNumber(workspaceId, planId, number)
                .map(version -> new MentoringPlanVersionDTO(
                        version.getId().number(), version.getPublishedAt(), documents.read(version.getDocument())))
                .orElseThrow(MentoringPlans::notFound);
    }

    /** A new plan for the workspace. Only admins see it until one of them publishes it. */
    public MentoringPlanDTO create(long workspaceId, PlanDocument draft) {
        hold(workspaceId);
        if (plans.countByWorkspaceId(workspaceId) >= MOST_PLANS) {
            throw refused("This workspace has " + MOST_PLANS + " plans. Delete one before you create another.");
        }
        var plan = plans.save(new MentoringPlan(workspaceId, documents.write(draft), now()));
        audit.record(ConfigAuditEntry.created(
                ConfigAuditEntityType.MENTORING_PLAN, plan.getId(), workspaceId, snapshot(plan)));
        return describe(plan);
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
        if (!personData.holdForAccountRecordWrite(admin)) {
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
            var newest = newestVersion(plan);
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
        if (audience == PlanAudience.WORKSPACE && !accountIds.isEmpty()) {
            throw refused("A plan for the whole workspace names nobody. Leave the list of people empty.");
        }
        hold(workspaceId);
        var admitted = admit(workspaceId, planId, Role.AUDIENCE, accountIds);
        return change(workspaceId, planId, revision, plan -> {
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
        return describe(plan);
    }

    private void hold(long workspaceId) {
        if (!workspaceLocks.holdActive(workspaceId)) throw notFound();
        owners.ofWorkspaceJob(workspaceId);
    }

    private MentoringPlan find(long workspaceId, UUID planId) {
        owners.ofWorkspaceJob(workspaceId);
        return plans.findByWorkspaceIdAndId(workspaceId, planId).orElseThrow(MentoringPlans::notFound);
    }

    private MentoringPlan lock(long workspaceId, UUID planId, long revision) {
        var plan = plans.lock(workspaceId, planId).orElseThrow(MentoringPlans::notFound);
        if (plan.getRevision() != revision) throw changedSinceShown();
        return plan;
    }

    /**
     * Holds the accounts and the memberships of the people whom the plan does not name yet. Every refusal is the same, so
     * it tells nothing about an account. It holds everybody's keys before the first account row, as an erasure does, and
     * asks only whether the plan exists: an entity read here would hide a change that {@link #lock} waits for.
     */
    private Set<Long> admit(long workspaceId, UUID planId, Role role, Set<Long> wanted) {
        if (!plans.existsByWorkspaceIdAndId(workspaceId, planId)) throw notFound();
        var added = new TreeSet<>(wanted);
        added.removeAll(named(people.findOfPlan(workspaceId, planId), role));
        personData.holdAccountsBeforeAdmission(added);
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
        return personData.holdForAccountRecordWrite(account)
                || (role == Role.AUDIENCE && personData.holdForAccountWrite(account));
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
        return named(people.findOfPlan(plan.getWorkspaceId(), plan.getId()), role);
    }

    private static Set<Long> named(Collection<Named> rows, Role role) {
        return rows.stream()
                .filter(row -> row.role() == role)
                .map(Named::accountId)
                .collect(Collectors.toSet());
    }

    private static Long[] array(Set<Long> accountIds) {
        return accountIds.toArray(Long[]::new);
    }

    private @Nullable MentoringPlanVersion newestVersion(MentoringPlan plan) {
        return versions.findFirstByWorkspaceIdAndIdPlanIdOrderByIdNumberDesc(plan.getWorkspaceId(), plan.getId())
                .orElse(null);
    }

    private MentoringPlanDTO describe(MentoringPlan plan) {
        var draft = documents.read(plan.getDraft());
        var newest = newestVersion(plan);
        var rows = people.findOfPlan(plan.getWorkspaceId(), plan.getId());
        var published = versions.findPublished(plan.getWorkspaceId(), plan.getId()).stream()
                .filter(version -> Integer.valueOf(version.number()).equals(plan.getPublishedVersion()))
                .findFirst();
        return new MentoringPlanDTO(
                plan.getId(),
                plan.getRevision(),
                draft,
                check.problems(draft),
                status(plan, newest != null),
                plan.getPublishedVersion(),
                published
                        .map(MentoringPlanVersionRepository.Published::publishedAt)
                        .orElse(null),
                persons(rows, Role.PUBLISHER).stream().findFirst().orElse(null),
                newest == null || !documents.read(newest.getDocument()).equals(draft),
                plan.getAudience(),
                persons(rows, Role.AUDIENCE),
                persons(rows, Role.CONTACT).stream().findFirst().orElse(null));
    }

    /** By name. A person whose erasure runs is left out: nobody may name them. */
    private List<PlanPersonDTO> persons(List<Named> rows, Role role) {
        return accounts.findAllByIds(named(rows, role)).values().stream()
                .sorted(Comparator.comparing(AccountSummaryQuery.AccountSummary::displayName)
                        .thenComparingLong(AccountSummaryQuery.AccountSummary::id))
                .map(account -> new PlanPersonDTO(Long.toString(account.id()), account.displayName()))
                .toList();
    }

    private static MentoringPlanStatus status(MentoringPlan plan, boolean hasVersion) {
        if (plan.getPublishedVersion() != null) return MentoringPlanStatus.PUBLISHED;
        return hasVersion ? MentoringPlanStatus.WITHDRAWN : MentoringPlanStatus.DRAFT;
    }

    private PlanAuditSnapshot snapshot(MentoringPlan plan) {
        var rows = people.findOfPlan(plan.getWorkspaceId(), plan.getId());
        return new PlanAuditSnapshot(
                documents.read(plan.getDraft()).name(),
                plan.getRevision(),
                plan.getAudience(),
                named(rows, Role.AUDIENCE).size(),
                !named(rows, Role.CONTACT).isEmpty(),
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

    private static ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "This plan does not exist.");
    }
}
