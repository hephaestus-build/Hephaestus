package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUser;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubEntity;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.label.Label;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.milestone.Milestone;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.Repository;
import jakarta.persistence.Column;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.MappedSuperclass;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;
import org.hibernate.annotations.ColumnDefault;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/**
 * What an issue and a pull request of GitHub have in common. Each has a table of its own. GitHub numbers both in one
 * series for each repository, so the repository and the number name one of them.
 */
@MappedSuperclass
@Getter
@Setter
@NoArgsConstructor
@ToString(callSuper = true)
public abstract class GitHubWork extends GitHubEntity {

    /** GitHub's id. Empty until GitHub sent it: a list of numbers stores a row before. */
    @Column(name = "native_id")
    private @Nullable Long nativeId;

    @Column(name = "node_id", columnDefinition = "text")
    private @Nullable String nodeId;

    public boolean identify(long databaseId, @Nullable String node) {
        if (nativeId != null && nativeId != databaseId) throw new IllegalStateException("GitHub work identity changed");
        boolean changed = nativeId == null;
        nativeId = databaseId;
        if (node != null && !node.isBlank() && nodeId == null) {
            nodeId = node;
            changed = true;
        }
        return changed;
    }

    /** Categorical scheduling facts recorded by the SCM mirror; absent state remains unknown. */
    public Map<String, String> reviewState() {
        return state == null ? Map.of() : Map.of("state", state.name());
    }

    private int number;

    @NonNull
    @Enumerated(EnumType.STRING)
    private State state;

    @NonNull
    @Column(length = 1024)
    private String title;

    @Column(columnDefinition = "TEXT")
    @ToString.Exclude
    private @Nullable String body;

    private @Nullable String htmlUrl;

    /**
     * Whether an erasure removed the row's authored text. Only the database writes it: it never clears, and the row
     * keeps its erased text on every later write (#6208).
     */
    @Column(name = "authored_text_erased", nullable = false, insertable = false, updatable = false)
    @ColumnDefault("false")
    @Setter(AccessLevel.NONE)
    private boolean authoredTextErased;

    @ColumnDefault("false")
    private boolean isLocked;

    private @Nullable Instant closedAt;

    /** Who closed the work at {@link #closedAt}. Null for a merge and where no event named them. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "closed_by_id", insertable = false, updatable = false)
    @Setter(AccessLevel.NONE)
    @ToString.Exclude
    private @Nullable ProviderUser closedBy;

    /** Who closed the work then. Work that was closed again since names only its last closer. */
    public @Nullable ProviderUser closedByAt(Instant at) {
        return closedAt != null && closedAt.truncatedTo(ChronoUnit.SECONDS).equals(at.truncatedTo(ChronoUnit.SECONDS))
                ? closedBy
                : null;
    }

    private @Nullable Integer commentsCount;

    /**
     * When GitHub was last asked for the comments of this work, and for a pull request also for its reviews and
     * threads: a read begun earlier records none of it. Null until one was stored.
     */
    @Column(name = "discussions_observed_at")
    private @Nullable Instant discussionsObservedAt;

    /**
     * Whether the last read of this work from GitHub reached the end of its threads, reviews and comments: false
     * when it did not, null when no such read happened. Only the repository writes this flag, so no stale entity can
     * overwrite it.
     */
    @Column(name = "discussion_read_whole", insertable = false, updatable = false)
    private @Nullable Boolean discussionReadWhole;

    /**
     * When the sync last stored this issue with its comments, or this pull request with its reviews and review
     * comments. The sync reads from here on.
     */
    private @Nullable Instant lastSyncAt;

    // Retain source ids for item and activity references. Sync can clear a tombstone when an item reappears.
    // Read-specific filtering is defined in ADR 0024.
    @Column(name = "deleted_at")
    private @Nullable Instant deletedAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "author_id")
    @ToString.Exclude
    private @Nullable ProviderUser author;

    /** Each subclass names its own table of labels. */
    @ManyToMany
    @ToString.Exclude
    private Set<Label> labels = new HashSet<>();

    /** Each subclass names its own table of assignees. */
    @ManyToMany
    @ToString.Exclude
    private Set<ProviderUser> assignees = new HashSet<>();

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "milestone_id")
    @ToString.Exclude
    private @Nullable Milestone milestone;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "repository_id", nullable = false)
    private Repository repository;

    public enum State {
        OPEN,
        CLOSED,
        /** Only a pull request can have it. */
        MERGED,
    }

    public boolean isOpen() {
        return state == State.OPEN;
    }

    public abstract boolean isPullRequest();
}
