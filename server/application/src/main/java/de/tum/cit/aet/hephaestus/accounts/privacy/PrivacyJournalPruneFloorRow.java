package de.tum.cit.aet.hephaestus.accounts.privacy;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * The highest boundary below which journal retention deleted rows. Every fact recorded before it committed before
 * the oldest backup that a restore can use, so the backup holds its effect.
 */
@Entity
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Table(name = "privacy_journal_prune_floor")
class PrivacyJournalPruneFloorRow {

    @Id
    private short id;

    @Column(nullable = false)
    private Instant prunedBefore;
}
