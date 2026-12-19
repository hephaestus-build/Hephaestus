package de.tum.cit.aet.hephaestus.integration.scm.domain.milestone;

import de.tum.cit.aet.hephaestus.integration.scm.domain.common.BaseGitServiceEntity;
import de.tum.cit.aet.hephaestus.integration.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.integration.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.integration.scm.domain.user.User;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import java.util.HashSet;
import java.util.Set;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.DynamicUpdate;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

// A flush writes only the columns this transaction changed, so an ordinary save names no key column and keeps the
// weaker row lock beside the authored-text trigger (#6208).
@DynamicUpdate
@Entity
@Table(
        name = "milestone",
        uniqueConstraints = {
            @UniqueConstraint(
                    name = "uk_milestone_number_repository",
                    columnNames = {"number", "repository_id"}),
            @UniqueConstraint(
                    name = "uq_milestone_provider_native_id",
                    columnNames = {"provider_id", "native_id"}),
        })
@Getter
@Setter
@NoArgsConstructor
@ToString(callSuper = true)
public class Milestone extends BaseGitServiceEntity {

    /**
     * Whether an erasure removed the row's authored text. Only the database writes it: it never clears, and the row
     * keeps its erased text on every later write (#6208).
     */
    @Column(name = "authored_text_erased", nullable = false, insertable = false, updatable = false)
    @ColumnDefault("false")
    @Setter(AccessLevel.NONE)
    private boolean authoredTextErased;

    private int number;

    @NonNull
    @Enumerated(EnumType.STRING)
    private State state;

    @NonNull
    private String htmlUrl;

    @NonNull
    private String title;

    @Column(columnDefinition = "TEXT")
    private @Nullable String description;

    private @Nullable Instant closedAt;

    private @Nullable Instant dueOn;

    @Column(name = "open_issues_count", nullable = false)
    private int openIssuesCount;

    @Column(name = "closed_issues_count", nullable = false)
    private int closedIssuesCount;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "creator_id")
    @ToString.Exclude
    private @Nullable User creator;

    @OneToMany(mappedBy = "milestone")
    @ToString.Exclude
    private Set<Issue> issues = new HashSet<>();

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "repository_id")
    @ToString.Exclude
    private Repository repository;

    /**
     * Timestamp of the last successful sync for this milestone from the Git provider.
     * <p>
     * This is ETL infrastructure used by the sync engine to track when this milestone
     * was last synchronized via GraphQL. Used to implement sync cooldown logic
     * and detect stale data.
     */
    private Instant lastSyncAt;

    /**
     * Removes this milestone from all referencing issues (recommended before deletion).
     * <p>
     * This ensures data integrity by nullifying the milestone reference on issues
     * before the milestone is deleted, preventing orphaned foreign key references.
     */
    public void removeAllIssues() {
        this.issues.forEach(issue -> issue.setMilestone(null));
        this.issues.clear();
    }

    public enum State {
        OPEN,
        CLOSED,
    }
}
