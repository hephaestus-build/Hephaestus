package de.tum.cit.aet.hephaestus.accounts.account.restore;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Immutable;

/**
 * The one row of the last database restore. While it is missing, the instance was never restored. The erasure recovery
 * writes it once for each restore (ADR 0140 decision 8), and a client that reads a new time drops its cached data.
 */
@Entity
@Immutable
@Table(name = "database_restore")
@Getter
@NoArgsConstructor
class DatabaseRestore {
    @Id
    private Long id;

    /** When the restore finished. */
    @Column(name = "restored_at", nullable = false)
    private Instant restoredAt;

    /** The recovery point of the restore: the time of the backup that the database came from. */
    @Column(name = "restore_point", nullable = false)
    private Instant restorePoint;
}
