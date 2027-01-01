package de.tum.cit.aet.hephaestus.profile.privacy;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.ErasesColumns;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ExportSources;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.RestoredRecordDeletions;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.profile.Profiles;
import de.tum.cit.aet.hephaestus.profile.goals.LearningGoalRepository;
import de.tum.cit.aet.hephaestus.profile.preferences.FeedbackPreferenceRepository;
import de.tum.cit.aet.hephaestus.profile.reflections.OwnNoteRepository;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** What a person removed from their profile. It stays removed after a retry, a late call of Hephaestus and a restore. */
@Component
@NamedInterface(name = "privacy", propagate = false)
@ConditionalOnServerRole
@OwnerScope.StoredOwnerOperation
@ErasesColumns({"learning_goal.account_id", "feedback_preference.account_id", "own_note.account_id"})
@RequiredArgsConstructor
@Transactional
public class ProfileRemovalAdapter implements RestoredRecordDeletions {
    private static final String RECORD = "recordId";
    private static final String JOINED = "joinedIds";

    private final LearningGoalRepository goals;
    private final FeedbackPreferenceRepository preferences;
    private final OwnNoteRepository notes;
    private final ExportSources exports;
    private final OwnerScope owners;
    private final PrivacyJournal journal;

    /**
     * One fact names the record and each record that it took in. Thus no part of the deletion is confirmed before the
     * others, and a restore deletes all of them again.
     */
    public void record(UUID id, UUID... joined) {
        journal.record(
                id,
                PrivacyJournalKind.RECORD_DELETED,
                joined.length == 0 ? Map.of(RECORD, id) : Map.of(RECORD, id, JOINED, List.of(joined)));
    }

    /**
     * A lost reply or a pending journal write can retry the same exact deletion. It is confirmed only when the journal
     * has it, also while a newer record exists.
     */
    public void confirm(UUID id) {
        if (!contains(id)) throw Profiles.changed();
    }

    public boolean contains(UUID id) {
        return journal.confirmIfRecorded(id, PrivacyJournalKind.RECORD_DELETED, Map.of(RECORD, id))
                || journal.confirmIfRecorded(null, PrivacyJournalKind.RECORD_DELETED, Map.of(JOINED, List.of(id)));
    }

    /** Clears the profile in the transaction that ends the account. */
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
