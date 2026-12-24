package de.tum.cit.aet.hephaestus.mentor.memory;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountMembershipQuery;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountPersonalGoalExport;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataErasureAudit;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataWriteFence;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorCheckInRepository;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * The account's personal goal. Only a private answer to the person reads its words ({@link #goalForAnswer}). Other
 * packages of the mentor ask for its id, and {@code PersonalGoalReadersArchitectureTest} refuses each other call.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class PersonalGoals {
    private final PersonalGoalRepository goals;
    private final OwnerScope owners;
    private final PersonDataWriteFence writeFence;
    private final PrivacyJournal journal;
    private final PersonDataErasureAudit erasureAudit;
    private final MentorCheckInRepository checkIns;
    private final AccountMembershipQuery memberships;

    @Transactional(readOnly = true)
    public PersonalGoalDTO read(PersonAct act) {
        return goals.findById(owners.fromPrincipal(act))
                .map(this::shown)
                .orElseGet(() -> new PersonalGoalDTO(0L, null, null));
    }

    /** Saves the words, and the workspace whose answers may use them. A save without one takes the goal out of answers. */
    @Transactional
    public PersonalGoalDTO save(PersonAct act, long revision, String words, @Nullable String workspaceSlug) {
        long owner = admitWrite(act);
        Long workspace = workspaceSlug == null ? null : ownWorkspace(owner, workspaceSlug);
        PersonalGoal goal = goals.findById(owner).orElseGet(() -> new PersonalGoal(owner));
        requireRevision(goal, revision);
        goal.save(words, workspace);
        return shown(goals.saveAndFlush(goal));
    }

    @Transactional
    public PersonalGoalDTO forget(PersonAct act, long revision) {
        long owner = admitWrite(act);
        PersonalGoal goal = goals.findById(owner).orElseThrow(PersonalGoals::changed);
        var id = goal.getGoalId();
        if (id == null) throw changed();
        var refs = Map.<String, Object>of("recordId", id);
        if (goal.getWords() == null) {
            // A lost reply or a pending journal write can retry the same exact deletion.
            if (revision != goal.getRevision() - 1
                    || !journal.confirmIfRecorded(id, PrivacyJournalKind.RECORD_DELETED, refs)) throw changed();
        } else {
            requireRevision(goal, revision);
            forget(goal, id);
            journal.record(id, PrivacyJournalKind.RECORD_DELETED, refs);
        }
        erasureAudit.requestedByOwner(owner);
        return shown(goal);
    }

    /**
     * The id of the account's goal while it keeps its words. An edit keeps the id, and Forget removes the words, so a
     * later save mints a new id. The caller's transaction binds the account as its owner.
     */
    @Transactional(propagation = Propagation.MANDATORY, readOnly = true)
    public @Nullable UUID keptGoalId(long accountId) {
        return findKeptGoalId(accountId);
    }

    /**
     * {@link #keptGoalId}, after the goal's owner lock, which Save and Forget also take. A check-in that links the goal
     * in the caller's transaction is then deleted by a later Forget, never missed by an earlier one.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public @Nullable UUID lockKeptGoalId(long accountId) {
        goals.lockOwner(accountId);
        return findKeptGoalId(accountId);
    }

    /**
     * The goal for one private answer to the account in the workspace. It is empty unless the person saved the goal for
     * this workspace, so no other workspace's model gets the words. The caller's transaction binds the account as its
     * owner.
     */
    @Transactional(propagation = Propagation.MANDATORY, readOnly = true)
    public Optional<GoalForAnswer> goalForAnswer(long accountId, long workspaceId) {
        return goals.findById(accountId)
                .filter(goal -> Objects.equals(goal.getWorkspaceId(), workspaceId))
                .flatMap(goal -> {
                    UUID id = goal.getGoalId();
                    String words = goal.getWords();
                    return id == null || words == null ? Optional.empty() : Optional.of(new GoalForAnswer(id, words));
                });
    }

    /** The export publisher already holds the owner and export source fence. */
    @Transactional(propagation = Propagation.MANDATORY)
    public AccountPersonalGoalExport.@Nullable Goal goalForExport(long accountId) {
        PersonalGoal goal = goals.findById(accountId).orElse(null);
        if (goal == null) return null;
        String words = goal.getWords();
        if (words == null) return null;
        Long workspace = goal.getWorkspaceId();
        return new AccountPersonalGoalExport.Goal(
                words,
                workspace == null
                        ? null
                        : memberships
                                .workspace(workspace)
                                .map(AccountMembershipQuery.WorkspaceView::workspaceSlug)
                                .orElse(null));
    }

    /** Forgets the restored goal again when it is one of {@code goalIds}. The caller's transaction binds the owner. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void forgetAgain(long accountId, Set<UUID> goalIds) {
        goals.findById(accountId).ifPresent(goal -> {
            var id = goal.getGoalId();
            if (goal.getWords() != null && id != null && goalIds.contains(id)) forget(goal, id);
        });
    }

    /** Deletes the row with its account. The caller's transaction binds the owner. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void erase(long accountId) {
        goals.deleteByAccountId(accountId);
    }

    /** The goal's words go, and with them the check-ins about the goal. */
    private void forget(PersonalGoal goal, UUID id) {
        goal.forget();
        goals.saveAndFlush(goal);
        checkIns.deleteAboutGoal(goal.getAccountId(), id);
    }

    /** The goal as its owner sees it. It names its workspace only while the person is a member there. */
    private PersonalGoalDTO shown(PersonalGoal goal) {
        Long workspace = goal.getWorkspaceId();
        PersonalGoalDTO.UsedIn usedIn = workspace == null
                ? null
                : memberships.membershipsForAccount(goal.getAccountId()).stream()
                        .filter(membership -> membership.workspaceId().equals(workspace))
                        .map(membership ->
                                new PersonalGoalDTO.UsedIn(membership.workspaceSlug(), membership.workspaceName()))
                        .findFirst()
                        .orElse(null);
        return new PersonalGoalDTO(goal.getRevision(), goal.getWords(), usedIn);
    }

    private long ownWorkspace(long accountId, String slug) {
        return memberships.membershipsForAccount(accountId).stream()
                .filter(membership -> membership.workspaceSlug().equals(slug))
                .map(AccountMembershipQuery.MembershipView::workspaceId)
                .findFirst()
                .orElseThrow(() ->
                        new ResponseStatusException(HttpStatus.NOT_FOUND, "You are not a member of this workspace."));
    }

    private @Nullable UUID findKeptGoalId(long accountId) {
        return goals.findByAccountIdAndWordsIsNotNull(accountId)
                .map(PersonalGoalRepository.KeptGoal::getGoalId)
                .orElse(null);
    }

    private long admitWrite(PersonAct act) {
        long accountId = owners.fromPrincipal(act);
        if (!writeFence.holdForAccountRecordWrite(accountId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "This account cannot change a goal.");
        }
        goals.lockOwner(accountId);
        return accountId;
    }

    private static void requireRevision(PersonalGoal goal, long revision) {
        if (goal.getRevision() != revision) throw changed();
    }

    private static ResponseStatusException changed() {
        return new ResponseStatusException(HttpStatus.CONFLICT, "Your goal changed. Open it again before you save.");
    }
}
