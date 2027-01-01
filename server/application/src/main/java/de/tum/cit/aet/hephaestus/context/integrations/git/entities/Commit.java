package de.tum.cit.aet.hephaestus.context.integrations.git.entities;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.ScmEventPayload.CommitData;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.OneToMany;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;
import org.hibernate.annotations.ColumnDefault;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/**
 * Entity representing a Git commit.
 * <p>
 * Uses an auto-generated Long ID as primary key. The SHA is stored as a regular
 * column with a unique constraint on (sha, repository_id) since the same commit
 * SHA can appear in multiple repositories (e.g., forks).
 * <p>
 * This is provider-agnostic and does not extend BaseGitServiceEntity since
 * commits don't have provider-specific database IDs.
 */
@Entity
@Table(
        schema = "git",
        name = "commit",
        uniqueConstraints = {
            @UniqueConstraint(
                    name = "uq_git_commit_id_repository",
                    columnNames = {"id", "repository_id"}),
            @UniqueConstraint(
                    name = "uq_git_commit_sha_repository",
                    columnNames = {"sha", "repository_id"})
        },
        indexes = {
            @Index(name = "idx_git_commit_repository_id", columnList = "repository_id"),
            @Index(name = "idx_git_commit_authored_at", columnList = "authored_at"),
        })
@Getter
@Setter
@NoArgsConstructor
@ToString
public class Commit {
    public static final int MESSAGE_LENGTH = 1024;

    /**
     * Auto-generated primary key.
     */
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /**
     * The full SHA-1 or SHA-256 hash of the commit.
     * Unique within a repository (enforced by table constraint on sha + repository_id).
     */
    @Column(length = 64, nullable = false)
    @NonNull
    private String sha;

    /**
     * The commit message (first line / subject).
     */
    @NonNull
    @Column(length = MESSAGE_LENGTH, nullable = false)
    private String message;

    /**
     * The full commit message body (excluding subject line), if available.
     */
    @Column(columnDefinition = "TEXT")
    @ToString.Exclude
    private @Nullable String messageBody;

    /**
     * The timestamp when the commit was authored.
     * This is different from committedAt - authoredAt is when the original
     * code change was created, committedAt is when it was applied.
     */
    @NonNull
    @Column(nullable = false)
    private Instant authoredAt;

    /**
     * The timestamp when the commit was committed.
     */
    @NonNull
    @Column(nullable = false)
    private Instant committedAt;

    /**
     * Number of additions in this commit.
     */
    private int additions;

    /**
     * Number of deletions in this commit.
     */
    private int deletions;

    /**
     * Number of files changed in this commit.
     */
    private int changedFiles;

    /**
     * Number of parent commits. 0 = root commit, 1 = normal commit, 2+ = merge commit.
     * Null when the commit has not been enriched yet.
     */
    @Column(name = "parent_count")
    private Integer parentCount;

    /**
     * The time when this commit was last synced.
     */
    private Instant lastSyncAt;

    /** Every later write must preserve the erasure of an author's or co-author's message. */
    @Column(name = "text_erased", nullable = false, insertable = false, updatable = false)
    @ColumnDefault("false")
    @Setter(AccessLevel.NONE)
    private boolean textErased;

    /**
     * Audit timestamp: when this entity was first persisted.
     */
    @Column(name = "created_at")
    private Instant createdAt;

    /**
     * Audit timestamp: when this entity was last modified.
     */
    @Column(name = "updated_at")
    private Instant updatedAt;

    @PrePersist
    protected void onCreate() {
        Instant now = Instant.now();
        if (createdAt == null) {
            createdAt = now;
        }
        if (updatedAt == null) {
            updatedAt = now;
        }
    }

    @PreUpdate
    protected void onUpdate() {
        updatedAt = Instant.now();
    }

    /** Set only after complete Git details and file changes have been persisted together. */
    @Column(name = "git_details_captured_at")
    private @Nullable Instant gitDetailsCapturedAt;

    // Relationships

    /** The row of {@code git.repository}: the repository of any tool has the same id in the tool's own table. */
    @Column(name = "repository_id", nullable = false)
    private Long repositoryId;

    /**
     * The file changes in this commit.
     * Uses a List instead of Set because new (unsaved) CommitFileChange entities
     * all have id=null, causing HashSet to treat them as equal and silently dropping
     * all but one. ArrayList preserves all file changes until they are persisted.
     */
    @OneToMany(mappedBy = "commit", cascade = CascadeType.ALL, orphanRemoval = true)
    @ToString.Exclude
    private List<CommitFileChange> fileChanges = new ArrayList<>();

    // Helper Methods

    /**
     * Adds a file change to this commit and maintains bidirectional consistency.
     */
    public void addFileChange(CommitFileChange fileChange) {
        if (fileChange != null) {
            this.fileChanges.add(fileChange);
            fileChange.setCommit(this);
        }
    }

    /**
     * Removes a file change from this commit and maintains bidirectional consistency.
     */
    public void removeFileChange(CommitFileChange fileChange) {
        if (fileChange != null) {
            this.fileChanges.remove(fileChange);
            fileChange.setCommit(null);
        }
    }

    // Proxy-aware, like BaseGitServiceEntity#equals.
    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof Commit that)) return false;
        return id != null && id.equals(that.getId());
    }

    @Override
    public int hashCode() {
        return getClass().hashCode();
    }

    public CommitData eventData() {
        return new CommitData(
                getId(),
                getSha(),
                getMessage(),
                getAuthoredAt(),
                getAdditions(),
                getDeletions(),
                getChangedFiles(),
                getRepositoryId());
    }
}
