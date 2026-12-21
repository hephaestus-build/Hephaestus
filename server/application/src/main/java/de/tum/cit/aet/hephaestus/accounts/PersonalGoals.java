package de.tum.cit.aet.hephaestus.accounts;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.PersonalGoalForgetContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataErasureAudit;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataWriteFence;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.accounts.spi.KeptGoals;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class PersonalGoals {
    private final PersonalGoalRepository goals;
    private final OwnerScope owners;
    private final PersonDataWriteFence writeFence;
    private final PrivacyJournal journal;
    private final PersonDataErasureAudit erasureAudit;
    private final List<PersonalGoalForgetContributor> forgetContributors;

    @Transactional(readOnly = true)
    public PersonalGoalDTO read(PersonAct act) {
        return goals.findById(owners.fromPrincipal(act))
                .map(PersonalGoalDTO::of)
                .orElseGet(() -> new PersonalGoalDTO(0L, null));
    }

    @Transactional
    public PersonalGoalDTO save(PersonAct act, long revision, String words) {
        long owner = admitWrite(act);
        PersonalGoal goal = goals.findById(owner).orElseGet(() -> new PersonalGoal(owner));
        requireRevision(goal, revision);
        goal.save(words);
        return PersonalGoalDTO.of(goals.saveAndFlush(goal));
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
            goal.forget();
            goals.saveAndFlush(goal);
            forgetContributors.forEach(contributor -> contributor.goalForgotten(owner, id));
            journal.record(id, PrivacyJournalKind.RECORD_DELETED, refs);
        }
        erasureAudit.requestedByOwner(owner);
        return PersonalGoalDTO.of(goal);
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

    /** The export publisher already holds the owner and export source fence. */
    @Transactional(propagation = Propagation.MANDATORY)
    public @Nullable String wordsForExport(long accountId) {
        return goals.findById(accountId).map(PersonalGoal::getWords).orElse(null);
    }

    /** The account's goal with its words, while it keeps them. The caller's transaction binds the account as its owner. */
    @Transactional(propagation = Propagation.MANDATORY, readOnly = true)
    public Optional<KeptGoals.Goal> keptGoal(long accountId) {
        return goals.findById(accountId).flatMap(goal -> {
            var id = goal.getGoalId();
            var words = goal.getWords();
            return id == null || words == null
                    ? Optional.empty()
                    : Optional.of(new KeptGoals.Goal(id, goal.getRevision(), words));
        });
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
