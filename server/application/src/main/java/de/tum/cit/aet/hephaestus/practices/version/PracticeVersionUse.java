package de.tum.cit.aet.hephaestus.practices.version;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Immutable;
import org.jspecify.annotations.Nullable;

/**
 * A version of a practice came into use. A database trigger on {@code practice} writes each row, and the ids of one
 * practice give the order. The creation time of a version does not say when it was in use.
 */
@Entity
@Immutable
@Table(
        name = "practice_version_use",
        indexes = {
            @Index(name = "idx_practice_version_use_practice", columnList = "workspace_id, practice_id, id"),
            @Index(
                    name = "idx_practice_version_use_version",
                    columnList = "practice_version_id, practice_id, workspace_id")
        })
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class PracticeVersionUse {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private @Nullable Long id;

    @Column(name = "workspace_id", nullable = false, updatable = false)
    private long workspaceId;

    @Column(name = "practice_id", nullable = false, updatable = false)
    private long practiceId;

    @Column(name = "practice_version_id", nullable = false, updatable = false)
    private long practiceVersionId;

    @Column(name = "used_at", nullable = false, updatable = false)
    private Instant usedAt;
}
