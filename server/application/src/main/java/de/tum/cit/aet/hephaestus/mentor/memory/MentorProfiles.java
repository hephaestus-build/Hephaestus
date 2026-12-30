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
import de.tum.cit.aet.hephaestus.mentor.export.MentorAccountErasure;
import de.tum.cit.aet.hephaestus.mentor.export.MentorContent;
import de.tum.cit.aet.hephaestus.mentor.memory.MentorProfileDTO.FeedbackPreferenceDTO;
import de.tum.cit.aet.hephaestus.mentor.memory.MentorProfileDTO.LearningGoalDTO;
import de.tum.cit.aet.hephaestus.mentor.memory.MentorProfileDTO.OwnNoteDTO;
import de.tum.cit.aet.hephaestus.mentor.memory.MentorProfileChanges.AddLearningGoalDTO;
import de.tum.cit.aet.hephaestus.mentor.memory.MentorProfileChanges.AddOwnNoteDTO;
import de.tum.cit.aet.hephaestus.mentor.memory.MentorProfileChanges.SaveFeedbackPreferenceDTO;
import de.tum.cit.aet.hephaestus.mentor.memory.MentorProfileChanges.SaveLearningGoalDTO;
import de.tum.cit.aet.hephaestus.mentor.memory.MentorProfileChanges.SaveOwnNoteDTO;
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
import java.util.stream.Stream;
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
public class MentorProfiles implements MentorAccountErasure, MentorContent {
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

    /**
     * What the Mentor of this account reads. The session's door has checked that it is theirs. An ended goal stays on the
     * person's page, and no model gets it.
     */
    @Transactional(readOnly = true)
    public MentorProfileDTO forSession(long account) {
        owners.ofJob(account);
        var all = view(account);
        return new MentorProfileDTO(
                all.goals().stream()
                        .filter(goal -> goal.state() != LearningGoal.State.ENDED)
                        .toList(),
                all.preferences(),
                all.note());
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

    /** The ID is the server's, so a new record never has the ID of a deleted one. */
    public MentorProfileDTO saveNewGoal(AddLearningGoalDTO value) {
        long account = lockOwn();
        boolean there = goals.findByAccountIdOrderByCreatedAtAscIdAsc(account).stream()
                .anyMatch(goal -> goal.getState() == LearningGoal.State.ACTIVE
                        && goal.getWords().equals(value.words()));
        if (!there) {
            goals.saveAndFlush(newGoal(
                    UUID.randomUUID(),
                    account,
                    LearningGoal.StartedBy.PERSON,
                    value.words(),
                    LearningGoal.State.ACTIVE));
        }
        return view(account);
    }

    public MentorProfileDTO saveGoal(UUID id, SaveLearningGoalDTO value) {
        long account = lockOwn();
        var goal = goals.findByIdAndAccountId(id, account).orElseThrow(MentorProfiles::changed);
        if (goal.getRevision() != value.revision()) throw changed();
        goal.change(value.words(), value.state());
        goals.saveAndFlush(goal);
        return view(account);
    }

    private LearningGoal newGoal(
            UUID id, long account, LearningGoal.StartedBy startedBy, String words, LearningGoal.State state) {
        return new LearningGoal(
                id, account, startedBy, words, state, clock.instant().truncatedTo(ChronoUnit.MICROS));
    }

    public MentorProfileDTO removeGoal(UUID id, long revision) {
        long account = lockOwn();
        goals.findByIdAndAccountId(id, account)
                .ifPresentOrElse(
                        goal -> {
                            if (goal.getRevision() != revision) throw changed();
                            goals.delete(goal);
                            goals.flush();
                            removed(id);
                        },
                        () -> confirmRemoved(id));
        audit.requestedByOwner(account);
        return view(account);
    }

    public MentorProfileDTO savePreference(SaveFeedbackPreferenceDTO value) {
        long account = lockOwn();
        put(UUID.randomUUID(), account, value.onKind(), value.onId(), value.words());
        return view(account);
    }

    private Optional<FeedbackPreference> preference(long account, @Nullable String kind, @Nullable String target) {
        return preferences.findByAccountIdOrderById(account).stream()
                .filter(one -> Objects.equals(one.getOnKind(), kind) && Objects.equals(one.getOnId(), target))
                .findFirst();
    }

    /** One preference for one target. The ID is for a new one. */
    private void put(UUID id, long account, @Nullable String kind, @Nullable String target, String words) {
        requireTarget(kind, target);
        var one = preference(account, kind, target)
                .orElseGet(() -> new FeedbackPreference(id, account, kind, target, words));
        one.change(words);
        preferences.saveAndFlush(one);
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
                .findFirst()
                .ifPresentOrElse(this::delete, () -> confirmRemoved(id));
        audit.requestedByOwner(account);
        return view(account);
    }

    private void delete(FeedbackPreference one) {
        preferences.delete(one);
        preferences.flush();
        removed(one.getId(), one.getJoinedIds());
    }

    public MentorProfileDTO saveNewNote(AddOwnNoteDTO value) {
        long account = lockOwn();
        var note = notes.findByAccountId(account).orElse(null);
        if (note == null) notes.saveAndFlush(new OwnNote(UUID.randomUUID(), account, value.text()));
        else if (!note.getText().equals(value.text())) throw changed();
        return view(account);
    }

    public MentorProfileDTO saveNote(UUID id, SaveOwnNoteDTO value) {
        long account = lockOwn();
        var note = note(account, id).orElseThrow(MentorProfiles::changed);
        if (note.getRevision() != value.revision()) throw changed();
        note.change(value.text());
        notes.saveAndFlush(note);
        return view(account);
    }

    private Optional<OwnNote> note(long account, UUID id) {
        return notes.findByAccountId(account).filter(note -> note.getId().equals(id));
    }

    public MentorProfileDTO removeNote(UUID id, long revision) {
        long account = lockOwn();
        note(account, id)
                .ifPresentOrElse(
                        note -> {
                            if (note.getRevision() != revision) throw changed();
                            notes.delete(note);
                            notes.flush();
                            removed(id, note.getJoinedIds());
                        },
                        () -> confirmRemoved(id));
        audit.requestedByOwner(account);
        return view(account);
    }

    /** After a restore, the same record is deleted again, and with it each record that it took in. */
    private void removed(UUID id, UUID... joined) {
        Stream.concat(Stream.of(id), Stream.of(joined))
                .forEach(one -> journal.record(one, PrivacyJournalKind.RECORD_DELETED, Map.of("recordId", one)));
    }

    /**
     * A lost reply or a pending journal write can retry the same exact deletion. It is confirmed only when the journal
     * has it, also while a newer record exists.
     */
    private void confirmRemoved(UUID id) {
        if (!wasRemoved(id)) throw changed();
    }

    private boolean wasRemoved(UUID id) {
        return journal.confirmIfRecorded(id, PrivacyJournalKind.RECORD_DELETED, Map.of("recordId", id));
    }

    /** The ID of what the Mentor makes comes from its call, so a repeated call never makes it twice. */
    private static UUID madeBy(long account, String key) {
        return UUID.nameUUIDFromBytes((account + "/" + key).getBytes(StandardCharsets.UTF_8));
    }

    /**
     * A goal that the Mentor writes after the person asked for it or agreed. Without an ID it starts a new goal. A goal
     * that the person removed stays removed, so the call can change nothing.
     */
    public void mentorSetsGoal(long account, @Nullable UUID id, String key, String words, String stateName) {
        var state = LearningGoal.State.valueOf(stateName.toUpperCase(Locale.ROOT));
        owners.ofJob(account);
        lock(account);
        if (id == null) {
            var made = madeBy(account, key);
            if (goals.findByIdAndAccountId(made, account).isPresent() || wasRemoved(made)) return;
            goals.saveAndFlush(newGoal(made, account, LearningGoal.StartedBy.MENTOR, words, state));
            return;
        }
        goals.findByIdAndAccountId(id, account).ifPresent(goal -> {
            goal.change(words, state);
            goals.saveAndFlush(goal);
        });
    }

    public void mentorSetsPreference(
            long account, @Nullable String kind, @Nullable String target, String key, String words) {
        owners.ofJob(account);
        lock(account);
        var made = madeBy(account, key);
        if (!wasRemoved(made)) put(made, account, kind, target, words);
    }

    public void mentorRemovesPreference(long account, @Nullable String kind, @Nullable String target) {
        owners.ofJob(account);
        lock(account);
        preference(account, kind, target).ifPresent(this::delete);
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

    /** A backup can bring back what the person removed. */
    public void removeAgain(long accountId, Set<UUID> recordIds) {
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
