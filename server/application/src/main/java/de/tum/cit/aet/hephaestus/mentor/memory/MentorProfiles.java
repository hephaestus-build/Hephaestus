package de.tum.cit.aet.hephaestus.mentor.memory;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner.PortableField;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner.Section;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ErasesColumns;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ExportSources;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataErasureAudit;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.RestoredRecordDeletions;
import de.tum.cit.aet.hephaestus.mentor.export.MentorAccountErasure;
import de.tum.cit.aet.hephaestus.mentor.export.MentorContent;
import de.tum.cit.aet.hephaestus.mentor.memory.MentorProfileDTO.FeedbackPreferenceDTO;
import de.tum.cit.aet.hephaestus.mentor.memory.MentorProfileDTO.LearningGoalDTO;
import de.tum.cit.aet.hephaestus.mentor.memory.MentorProfileDTO.OwnNoteDTO;
import de.tum.cit.aet.hephaestus.mentor.memory.SaveMentorProfileDTO.SaveFeedbackPreferenceDTO;
import de.tum.cit.aet.hephaestus.mentor.memory.SaveMentorProfileDTO.SaveLearningGoalDTO;
import de.tum.cit.aet.hephaestus.mentor.memory.SaveMentorProfileDTO.SaveOwnNoteDTO;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

/** The profile of a person: their goals, how they want feedback, and their own note. Their Mentor reads it fresh. */
@Service
@ConditionalOnServerRole
@OwnerScope.StoredOwnerOperation
@ErasesColumns({"learning_goal.account_id", "feedback_preference.account_id", "own_note.account_id"})
@RequiredArgsConstructor
@Transactional
public class MentorProfiles implements MentorAccountErasure, RestoredRecordDeletions, MentorContent {
    private final LearningGoalRepository goals;
    private final FeedbackPreferenceRepository preferences;
    private final OwnNoteRepository notes;
    private final ExportSources exports;
    private final OwnerScope owners;
    private final Removals removals;
    private final PrivacyJournal journal;
    private final PersonDataErasureAudit audit;
    private final Clock clock;

    @Transactional(readOnly = true)
    public MentorProfileDTO read() {
        return view(owners.fromPrincipal(PersonAct.fromPrincipal()));
    }

    /** The session's door has checked that the Mentor belongs to this account. */
    @Transactional(readOnly = true)
    public MentorProfileDTO forSession(long account) {
        owners.ofJob(account);
        return view(account);
    }

    private MentorProfileDTO view(long account) {
        return new MentorProfileDTO(
                goals.findByAccountIdOrderByCreatedAtAscIdAsc(account).stream()
                        .map(goal -> new LearningGoalDTO(
                                goal.getId(),
                                goal.getRevision(),
                                goal.getWords(),
                                goal.getStartedBy(),
                                goal.getState()))
                        .toList(),
                preferences.findByAccountIdOrderById(account).stream()
                        .map(one ->
                                new FeedbackPreferenceDTO(one.getId(), one.getOnKind(), one.getOnId(), one.getWords()))
                        .toList(),
                notes.findByAccountId(account)
                        .map(note -> new OwnNoteDTO(note.getId(), note.getRevision(), note.getText()))
                        .orElse(null));
    }

    /** The write fence of the account, then the key of the profile, in the order of the other person-owned writes. */
    private void lock(long account) {
        if (!removals.holdForAccount(account, Removals.AccountWrite.RECORD))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        goals.lockOwner(account);
        exports.changed(account);
    }

    private long lockOwn() {
        long account = owners.fromPrincipal(PersonAct.fromPrincipal());
        lock(account);
        return account;
    }

    private static ResponseStatusException changed() {
        return new ResponseStatusException(HttpStatus.CONFLICT, "Your profile changed. Open it again before you save.");
    }

    public MentorProfileDTO saveGoal(UUID id, SaveLearningGoalDTO value) {
        long account = lockOwn();
        var goal = goals.findByIdAndAccountId(id, account).orElse(null);
        if (goal == null) {
            if (value.revision() != 0) throw changed();
            goals.saveAndFlush(newGoal(id, account, LearningGoal.StartedBy.PERSON, value.words(), value.state()));
        } else {
            if (goal.getRevision() != value.revision()) throw changed();
            goal.change(value.words(), value.state());
            goals.saveAndFlush(goal);
        }
        return view(account);
    }

    private LearningGoal newGoal(
            UUID id, long account, LearningGoal.StartedBy startedBy, String words, LearningGoal.State state) {
        return new LearningGoal(
                id, account, startedBy, words, state, clock.instant().truncatedTo(ChronoUnit.MICROS));
    }

    public MentorProfileDTO removeGoal(UUID id, long revision) {
        long account = lockOwn();
        goals.findByIdAndAccountId(id, account).ifPresent(goal -> {
            if (goal.getRevision() != revision) throw changed();
            goals.delete(goal);
            goals.flush();
            removed(account, id);
        });
        return view(account);
    }

    public MentorProfileDTO savePreference(UUID id, SaveFeedbackPreferenceDTO value) {
        long account = lockOwn();
        requireTarget(value.onKind(), value.onId());
        var same = preference(account, value.onKind(), value.onId());
        if (same.isPresent() && !same.get().getId().equals(id)) throw changed();
        var own = preferences.findByAccountIdOrderById(account).stream()
                .filter(one -> one.getId().equals(id))
                .findFirst();
        // What a preference applies to never changes. Another target is another preference.
        if (own.isPresent() && same.isEmpty()) throw changed();
        put(id, account, value.onKind(), value.onId(), value.words(), same.orElse(null));
        return view(account);
    }

    private Optional<FeedbackPreference> preference(long account, @Nullable String kind, @Nullable String target) {
        return preferences.findByAccountIdOrderById(account).stream()
                .filter(one -> Objects.equals(one.getOnKind(), kind) && Objects.equals(one.getOnId(), target))
                .findFirst();
    }

    private void put(
            UUID id,
            long account,
            @Nullable String kind,
            @Nullable String target,
            String words,
            @Nullable FeedbackPreference current) {
        if (current == null) current = new FeedbackPreference(id, account, kind, target, words);
        else current.change(words);
        preferences.saveAndFlush(current);
    }

    private static void requireTarget(@Nullable String kind, @Nullable String target) {
        if ((kind == null) != (target == null)
                || (kind != null && kind.isBlank())
                || (target != null && target.isBlank())) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
    }

    public MentorProfileDTO removePreference(UUID id) {
        long account = lockOwn();
        preferences.findByAccountIdOrderById(account).stream()
                .filter(one -> one.getId().equals(id))
                .forEach(one -> {
                    preferences.delete(one);
                    preferences.flush();
                    removed(account, id);
                });
        return view(account);
    }

    public MentorProfileDTO saveNote(UUID id, SaveOwnNoteDTO value) {
        long account = lockOwn();
        var note = notes.findByAccountId(account).orElse(null);
        if (note == null) {
            if (value.revision() != 0) throw changed();
            note = new OwnNote(id, account, value.text());
        } else {
            if (!note.getId().equals(id) || note.getRevision() != value.revision()) throw changed();
            note.change(value.text());
        }
        notes.saveAndFlush(note);
        return view(account);
    }

    public MentorProfileDTO removeNote(UUID id, long revision) {
        long account = lockOwn();
        notes.findByAccountId(account).filter(note -> note.getId().equals(id)).ifPresent(note -> {
            if (note.getRevision() != revision) throw changed();
            notes.delete(note);
            notes.flush();
            removed(account, id);
        });
        return view(account);
    }

    /** After a restore, the same record is deleted again. */
    private void removed(long account, UUID id) {
        journal.record(id, PrivacyJournalKind.RECORD_DELETED, Map.of("recordId", id));
        audit.requestedByOwner(account);
    }

    /**
     * A goal that the Mentor writes after the person asked for it or agreed. A name that is no goal of this person
     * starts a new one. Its ID comes from the call, so a repeated call finds the goal that it made.
     */
    public void mentorSetsGoal(long account, String name, String key, String words, String stateName) {
        var state = LearningGoal.State.valueOf(stateName.toUpperCase(Locale.ROOT));
        owners.ofJob(account);
        lock(account);
        var made = UUID.nameUUIDFromBytes((account + "/" + key).getBytes(StandardCharsets.UTF_8));
        var goal = goals.findByAccountIdOrderByCreatedAtAscIdAsc(account).stream()
                .filter(one ->
                        one.getId().toString().equals(name) || one.getId().equals(made))
                .findFirst()
                .orElseGet(() -> newGoal(made, account, LearningGoal.StartedBy.MENTOR, words, state));
        goal.change(words, state);
        goals.saveAndFlush(goal);
    }

    public void mentorSetsPreference(long account, @Nullable String kind, @Nullable String target, String words) {
        owners.ofJob(account);
        lock(account);
        requireTarget(kind, target);
        put(
                UUID.randomUUID(),
                account,
                kind,
                target,
                words,
                preference(account, kind, target).orElse(null));
    }

    public void mentorRemovesPreference(long account, @Nullable String kind, @Nullable String target) {
        owners.ofJob(account);
        lock(account);
        preference(account, kind, target).ifPresent(one -> {
            preferences.delete(one);
            preferences.flush();
            journal.record(one.getId(), PrivacyJournalKind.RECORD_DELETED, Map.of("recordId", one.getId()));
        });
    }

    @Override
    public List<Section> sections(long accountId, ObjectMapper mapper) {
        owners.ofJob(accountId);
        var current = view(accountId);
        return List.of(new Section(
                PortableField.MENTOR_PROFILE, current.isEmpty() ? mapper.nullNode() : mapper.valueToTree(current)));
    }

    @Override
    public void eraseAccount(long accountId) {
        owners.ofJob(accountId);
        goals.lockOwner(accountId);
        exports.changed(accountId);
        goals.deleteAll(goals.findByAccountIdOrderByCreatedAtAscIdAsc(accountId));
        preferences.deleteAll(preferences.findByAccountIdOrderById(accountId));
        notes.findByAccountId(accountId).ifPresent(notes::delete);
    }

    @Override
    public void deleteAgain(long accountId, Set<UUID> recordIds) {
        owners.ofJob(accountId);
        goals.lockOwner(accountId);
        exports.changed(accountId);
        goals.deleteAll(goals.findByAccountIdOrderByCreatedAtAscIdAsc(accountId).stream()
                .filter(one -> recordIds.contains(one.getId()))
                .toList());
        preferences.deleteAll(preferences.findByAccountIdOrderById(accountId).stream()
                .filter(one -> recordIds.contains(one.getId()))
                .toList());
        notes.findByAccountId(accountId)
                .filter(note -> recordIds.contains(note.getId()))
                .ifPresent(notes::delete);
    }
}
