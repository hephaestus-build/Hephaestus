package de.tum.cit.aet.hephaestus.mentoring.memory;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ErasesColumns;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ExportSources;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.RestoredRecordDeletions;
import de.tum.cit.aet.hephaestus.mentoring.export.MentorAccountErasure;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** What a person removed from their profile. It stays removed after a retry, a late call of the Mentor and a restore. */
@Component
@ConditionalOnServerRole
@OwnerScope.StoredOwnerOperation
@ErasesColumns({"learning_goal.account_id", "feedback_preference.account_id", "own_note.account_id"})
@RequiredArgsConstructor
@Transactional
public class MentorProfileRemovalAdapter implements MentorAccountErasure, RestoredRecordDeletions {
    private final LearningGoalRepository goals;
    private final FeedbackPreferenceRepository preferences;
    private final OwnNoteRepository notes;
    private final ExportSources exports;
    private final OwnerScope owners;
    private final PrivacyJournal journal;

    /** After a restore, the same record is deleted again, and with it each record that it took in. */
    public void record(UUID id, UUID... joined) {
        Stream.concat(Stream.of(id), Stream.of(joined))
                .forEach(one -> journal.record(one, PrivacyJournalKind.RECORD_DELETED, Map.of("recordId", one)));
    }

    /**
     * A lost reply or a pending journal write can retry the same exact deletion. It is confirmed only when the journal
     * has it, also while a newer record exists.
     */
    public void confirm(UUID id) {
        if (!contains(id)) throw MentorProfiles.changed();
    }

    public boolean contains(UUID id) {
        return journal.confirmIfRecorded(id, PrivacyJournalKind.RECORD_DELETED, Map.of("recordId", id));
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
