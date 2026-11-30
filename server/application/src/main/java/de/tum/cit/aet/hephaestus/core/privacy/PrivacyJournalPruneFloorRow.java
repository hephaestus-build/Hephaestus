package de.tum.cit.aet.hephaestus.core.privacy;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * The highest boundary below which journal retention deleted rows. Every fact recorded before it committed before a
 * backup that a restore keeps, so a restore replays no journal object recorded before the restored boundary.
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
