package de.tum.cit.aet.hephaestus.workspaces.project;

import de.tum.cit.aet.hephaestus.accounts.core.auth.spi.AccountDirectory;
import de.tum.cit.aet.hephaestus.core.exception.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.core.exception.MentoringProblems;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataWriteFence;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.integration.core.spi.ContentAudienceGuard;
import de.tum.cit.aet.hephaestus.workspaces.integration.core.spi.TeamDecisionReferences;
import de.tum.cit.aet.hephaestus.workspaces.integration.core.spi.TeamDecisionReferences.Citation;
import de.tum.cit.aet.hephaestus.workspaces.integration.core.spi.TeamDecisionReferences.StoredRef;
import de.tum.cit.aet.hephaestus.workspaces.project.TeamDecisionRepository.Current;
import de.tum.cit.aet.hephaestus.workspaces.project.dto.RecordTeamDecisionRequestDTO;
import de.tum.cit.aet.hephaestus.workspaces.project.dto.TeamDecisionAuthorDTO;
import de.tum.cit.aet.hephaestus.workspaces.project.dto.TeamDecisionDTO;
import de.tum.cit.aet.hephaestus.workspaces.project.dto.TeamDecisionProblemDTO;
import de.tum.cit.aet.hephaestus.workspaces.project.spi.CitedTeamVersions;
import de.tum.cit.aet.hephaestus.workspaces.project.spi.ProjectTeams;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceQueries;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.ErrorResponseException;

/**
 * A team project's decisions about the problems of its work (ADR 0165 decision 8), for its current members only (ADR
 * 0167 decision 3 and the amendments of 2026-12-07). A workspace admin outside the team, a former member, another
 * team's member, an unknown team and a team of another workspace all get the same answer. Records are append-only: a
 * new record names the current record of its problem, which it supersedes.
 *
 * <p>Hephaestus never writes a note: the note is the member's own words, stored as sent. Each reference reads through
 * {@link TeamDecisionReferences} for the reader now, so a problem of an ended version, or one that the reader may not
 * read, reads as unavailable while the record stays.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
class TeamDecisionService {

    private static final Logger log = LoggerFactory.getLogger(TeamDecisionService.class);

    private final TeamDecisionRepository decisions;
    private final TeamDecisionReferences references;
    private final ContentAudienceGuard audience;
    private final CitedTeamVersions versions;
    private final ProjectTeams teams;
    private final AccountDirectory accounts;
    private final WorkspaceQueries workspaces;
    private final WorkspaceLocks workspaceLocks;
    private final PersonDataWriteFence writes;

    /**
     * The current decision of each problem of the team, newest first. With {@code problemId}, only the one about that
     * problem, also when the version of the decision has ended since. A read records nothing.
     */
    // One snapshot for the guard and the records: a reader removed while the request runs never sees a later record.
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<TeamDecisionDTO> list(long workspaceId, UUID teamId, @Nullable UUID problemId, long reader) {
        if (!audience.mayReadTeam(workspaceId, teamId, reader)) throw teamNotFound(teamId);
        var current = decisions.findCurrentOfTeam(workspaceId, teamId);
        if (problemId != null)
            current = chainOf(workspaceId, current, cite(workspaceId, teamId, problemId, reader)).stream()
                    .toList();
        return view(workspaceId, teamId, current, reader);
    }

    /**
     * Records the member's decision about the problem. The first decision about a problem names no earlier one; every
     * later one names the current one. Another member's decision in between makes the request stale: the caller reads
     * again and decides again.
     *
     * <p>Locks, in this order, as {@code TeamVersionWithdrawals} takes them up to the version: the workspace, the
     * account, the team's key, the member row, the team, then the team's decision writes, then the cited version
     * ({@code FOR SHARE}, which a withdrawal's {@code FOR NO KEY UPDATE} conflicts with). The version is read again
     * under that lock, so a version that a withdrawal or its expiry date ended since the citation was read is refused
     * as an unavailable problem. Each wait is bounded, and a busy lock fails the request as a conflict.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public TeamDecisionDTO record(long workspaceId, UUID teamId, RecordTeamDecisionRequestDTO request, long writer) {
        boolean admitted = workspaceLocks.holdActive(workspaceId)
                && teamMentoring(workspaceId)
                && writes.holdForAccountRecordWrite(writer)
                && teams.lockCurrentMember(workspaceId, teamId, writer);
        // One answer for each refusal, as for a team project that does not exist.
        if (!admitted) throw teamNotFound(teamId);
        decisions.holdTeamWrites(workspaceId, teamId);
        var cited = cite(workspaceId, teamId, request.problemId(), writer);
        // The citation was read without a lock: the version stays as it is now until this transaction ends.
        var version = new CitedTeamVersions.Ref(cited.teamItemId(), cited.versionId());
        if (!versions.holdAvailable(workspaceId, version)) throw problemNotFound(request.problemId());
        var chain = chainOf(workspaceId, decisions.findCurrentOfTeam(workspaceId, teamId), cited);
        UUID id = UUID.randomUUID();
        UUID supersedes = request.supersedes();
        UUID root;
        if (supersedes == null) {
            if (chain.isPresent()) throw changedSinceShown();
            root = id;
        } else if (chain.isPresent() && chain.get().id().equals(supersedes)) {
            root = chain.get().rootId();
        } else if (chain.isPresent()
                && decisions.existsByIdAndRootIdAndWorkspaceIdAndTeamId(
                        supersedes, chain.get().rootId(), workspaceId, teamId)) {
            // A record of this problem's chain that a later one replaced already: reading again helps.
            throw changedSinceShown();
        } else {
            // No record of this problem: unknown, or a record of another problem, which reading again never turns
            // into this one's.
            throw new EntityNotFoundException("team decision", supersedes.toString());
        }
        decisions.append(new TeamDecisionRepository.NewDecision(
                id,
                workspaceId,
                teamId,
                root,
                supersedes,
                cited.versionId(),
                cited.practiceId(),
                cited.problemIdentity(),
                request.state().name(),
                request.note(),
                writer));
        // The append dated the decision by the database clock after the check above, and an expiry date passes with no
        // write. A version that is still available now was available at that date, because an end is permanent.
        if (!versions.holdAvailable(workspaceId, version)) throw problemNotFound(request.problemId());
        log.info(
                "team.decision: recorded a decision: workspaceId={}, teamId={}, decisionId={}",
                workspaceId,
                teamId,
                id);
        var recorded = decisions.findCurrentOfTeam(workspaceId, teamId).stream()
                .filter(current -> current.id().equals(id))
                .toList();
        return view(workspaceId, teamId, recorded, writer).getFirst();
    }

    /** What a decision about the problem records, or not found when the account may not cite it now. */
    private Citation cite(long workspaceId, UUID teamId, UUID problemId, long accountId) {
        return references.cite(workspaceId, teamId, problemId, accountId).orElseThrow(() -> problemNotFound(problemId));
    }

    /**
     * The current record about the cited problem: the one of the same team item, practice and problem identity. A
     * record names only its version, so the item comes from the submission module.
     */
    private Optional<Current> chainOf(long workspaceId, List<Current> current, Citation cited) {
        var candidates = current.stream()
                .filter(head -> head.practiceId() == cited.practiceId()
                        && head.problemIdentity().equals(cited.problemIdentity()))
                .toList();
        if (candidates.isEmpty()) return Optional.empty();
        var items = versions.itemsOf(
                workspaceId,
                candidates.stream().map(Current::versionId).distinct().toList());
        return candidates.stream()
                .filter(head -> Long.valueOf(cited.teamItemId()).equals(items.get(head.versionId())))
                .findFirst();
    }

    private List<TeamDecisionDTO> view(long workspaceId, UUID teamId, List<Current> current, long reader) {
        if (current.isEmpty()) return List.of();
        var readable = references.resolve(
                workspaceId,
                teamId,
                current.stream().map(TeamDecisionService::stored).distinct().toList(),
                reader);
        Set<Long> authorIds = new HashSet<>();
        current.stream().map(Current::decidedBy).filter(Objects::nonNull).forEach(authorIds::add);
        Map<Long, AccountDirectory.AccountView> authors = authorIds.isEmpty() ? Map.of() : accounts.findAll(authorIds);
        Set<Long> members = Set.copyOf(teams.currentMemberAccounts(workspaceId, teamId));
        return current.stream()
                .map(head -> {
                    var problem = readable.get(stored(head));
                    return new TeamDecisionDTO(
                            head.id(),
                            head.rootId(),
                            head.state(),
                            head.note(),
                            head.decidedAt(),
                            author(head.decidedBy(), authors, members, reader),
                            problem == null
                                    ? null
                                    : new TeamDecisionProblemDTO(
                                            problem.problemId(), head.versionId(), problem.summary()));
                })
                .toList();
    }

    /** The author as the account names itself now, or null once an erasure removed them or started to. */
    private static @Nullable TeamDecisionAuthorDTO author(
            @Nullable Long id, Map<Long, AccountDirectory.AccountView> authors, Set<Long> members, long reader) {
        if (id == null) return null;
        var view = authors.get(id);
        if (view == null || view.erased()) return null;
        return new TeamDecisionAuthorDTO(view.displayName(), id == reader, !members.contains(id));
    }

    private static StoredRef stored(Current head) {
        return new StoredRef(head.versionId(), head.practiceId(), head.problemIdentity());
    }

    /**
     * Team projects exist only while team mentoring is on, as in {@link TeamProjectService}. A read asks the audience
     * guard, which holds the same rule. A record asks here, after its workspace lock, so the setting holds until the
     * record commits: a toggle waits for that lock.
     */
    private boolean teamMentoring(long workspaceId) {
        return workspaces
                .findById(workspaceId)
                .map(workspace -> workspace.features().teamMentorEnabled())
                .orElse(false);
    }

    private static EntityNotFoundException problemNotFound(UUID problemId) {
        return new EntityNotFoundException("problem", problemId.toString());
    }

    private static EntityNotFoundException teamNotFound(UUID teamId) {
        return new EntityNotFoundException("team project", teamId.toString());
    }

    private static ErrorResponseException changedSinceShown() {
        return new ErrorResponseException(HttpStatus.CONFLICT, MentoringProblems.changedSinceShown("decision"), null);
    }
}
