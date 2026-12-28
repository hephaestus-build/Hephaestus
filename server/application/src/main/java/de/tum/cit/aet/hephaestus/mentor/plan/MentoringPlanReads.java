package de.tum.cit.aet.hephaestus.mentor.plan;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountSummaryQuery;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.mentor.plan.MentoringPlanDTO.PlanPersonDTO;
import de.tum.cit.aet.hephaestus.mentor.plan.MentoringPlanPerson.Role;
import de.tum.cit.aet.hephaestus.mentor.plan.MentoringPlanPersonRepository.Named;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** What the admins of a workspace read of its Mentoring Plans: the drafts, the versions and the people beside them. */
@Service
@ConditionalOnServerRole
@OwnerScope.StoredOwnerOperation
@RequiredArgsConstructor
@Transactional
class MentoringPlanReads {
    private final MentoringPlanRepository plans;
    private final MentoringPlanVersionRepository versions;
    private final MentoringPlanPersonRepository people;
    private final PlanDocuments documents;
    private final PlanCheck check;
    private final AccountSummaryQuery accounts;
    private final OwnerScope owners;

    /** The plans, the one changed last first. */
    @Transactional(readOnly = true)
    public List<MentoringPlanSummaryDTO> list(long workspaceId) {
        owners.ofWorkspaceJob(workspaceId);
        var publishedOnce = Set.copyOf(versions.findPlansWithAVersion(workspaceId));
        return plans.findByWorkspaceIdOrderByUpdatedAtDescIdAsc(workspaceId).stream()
                .map(plan -> {
                    var draft = documents.read(plan.getDraft());
                    return new MentoringPlanSummaryDTO(
                            plan.getId(),
                            draft.name(),
                            status(plan, publishedOnce.contains(plan.getId())),
                            plan.getAudience(),
                            draft.milestones() == null ? 0 : draft.milestones().size(),
                            draft.startsOn(),
                            draft.endsOn(),
                            plan.getUpdatedAt());
                })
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
                .orElseThrow(MentoringPlanReads::notFound);
    }

    private MentoringPlan find(long workspaceId, UUID planId) {
        owners.ofWorkspaceJob(workspaceId);
        return plans.findByWorkspaceIdAndId(workspaceId, planId).orElseThrow(MentoringPlanReads::notFound);
    }

    /** Describes the plan as the caller's transaction sees it, so the answer to a change shows that change. */
    public MentoringPlanDTO describe(MentoringPlan plan) {
        var draft = documents.read(plan.getDraft());
        var newest = versions.findFirstByWorkspaceIdAndIdPlanIdOrderByIdNumberDesc(plan.getWorkspaceId(), plan.getId())
                .orElse(null);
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

    static Set<Long> named(Collection<Named> rows, Role role) {
        return rows.stream()
                .filter(row -> row.role() == role)
                .map(Named::accountId)
                .collect(Collectors.toSet());
    }

    static ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "This plan does not exist.");
    }
}
