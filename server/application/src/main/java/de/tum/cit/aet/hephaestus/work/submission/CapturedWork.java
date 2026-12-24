package de.tum.cit.aet.hephaestus.work.submission;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonOwned;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.SequenceGenerator;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * One piece of work that a member captures for a private review, such as one selection on a board. The source key that
 * the tool keeps on the selection names it. Only its owner reads it.
 */
@Entity
@PersonOwned
@Table(
        name = "captured_work",
        uniqueConstraints = {
            @UniqueConstraint(
                    name = "uk_captured_work_source",
                    columnNames = {"workspace_id", "account_id", "kind", "source_key"}),
            @UniqueConstraint(
                    name = "uk_captured_work_owner",
                    columnNames = {"id", "workspace_id", "account_id"})
        },
        indexes = @Index(name = "idx_captured_work_account", columnList = "account_id"))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class CapturedWork {
    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "captured_work_id")
    @SequenceGenerator(name = "captured_work_id", sequenceName = "submitted_work_id_seq", allocationSize = 1)
    @Column(name = "id", nullable = false)
    private Long id;

    @Column(name = "workspace_id", nullable = false)
    private long workspaceId;

    @Column(name = "account_id", nullable = false)
    private long accountId;

    @Column(name = "kind", nullable = false, length = 64)
    private String kind;

    @Column(name = "source_key", nullable = false)
    private UUID sourceKey;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;
}
