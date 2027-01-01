package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.common.BaseGitServiceEntity;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.pullrequest.HeadPipelineDetails;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUser;
import de.tum.cit.aet.hephaestus.context.integrations.git.commit.Commit;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabWord;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabWork;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.UnstoredNotes;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.label.GitLabLabel;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.milestone.GitLabMilestone;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.Project;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Converter;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.ForeignKey;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashSet;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** A merge request of a project. A row without a title was only named by another item and waits for its first read. */
@Entity
@Table(
        schema = "gitlab",
        name = "merge_request",
        uniqueConstraints =
                @UniqueConstraint(
                        name = "uq_merge_request",
                        columnNames = {"server_id", "native_id"}))
@Getter
@Setter
@NoArgsConstructor
@ToString(callSuper = true)
public class MergeRequest extends BaseGitServiceEntity implements GitLabWork {

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "project_id", foreignKey = @ForeignKey(name = "fk_merge_request_project"))
    @ToString.Exclude
    private Project project;

    private int iid;

    @Column(length = 1024)
    private @Nullable String title;

    @Column(columnDefinition = "TEXT")
    private @Nullable String description;

    @Column(columnDefinition = "TEXT")
    private @Nullable String webUrl;

    @Convert(converter = StateWord.class)
    @Column(length = 16)
    private @Nullable State state;

    private @Nullable Instant stateObservedAt;

    @Column(nullable = false)
    @ColumnDefault("false")
    private boolean draft;

    /** Whether the required approvals are there and GitLab lists at least one. Null when GitLab did not say it. */
    private @Nullable Boolean approved;

    /** GitLab's own word, in lower case. Null when GitLab did not say it. */
    @Column(length = 48)
    private @Nullable String detailedMergeStatus;

    /**
     * Whether a reviewer asks for changes. It names nobody, so it stands also when the reviewer was erased and has no
     * row. GitLab's status cannot say it: that names one reason of several.
     */
    @Column(nullable = false)
    @ColumnDefault("false")
    private boolean changesRequested;

    private @Nullable String sourceBranch;
    private @Nullable String targetBranch;

    @Column(length = 64)
    private @Nullable String headSha;

    @Column(length = 64)
    private @Nullable String baseSha;

    @Column(length = 64)
    private @Nullable String startSha;

    @Column(length = 64)
    private @Nullable String mergeCommitSha;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "author_id", foreignKey = @ForeignKey(name = "fk_merge_request_author"))
    @ToString.Exclude
    private @Nullable ProviderUser author;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "merge_user_id", foreignKey = @ForeignKey(name = "fk_merge_request_merge_user"))
    @ToString.Exclude
    private @Nullable ProviderUser mergeUser;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "closed_by_id", foreignKey = @ForeignKey(name = "fk_merge_request_closed_by"))
    @ToString.Exclude
    private @Nullable ProviderUser closedBy;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "milestone_id", foreignKey = @ForeignKey(name = "fk_merge_request_milestone"))
    @ToString.Exclude
    private @Nullable GitLabMilestone milestone;

    private @Nullable Integer additions;
    private @Nullable Integer deletions;
    private @Nullable Integer changedFiles;
    private @Nullable Integer commits;
    private @Nullable Integer userNotesCount;

    @Column(length = 64)
    private @Nullable String headPipelineSha;

    @Column(length = 32)
    private @Nullable String headPipelineStatus;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb")
    private @Nullable HeadPipelineDetails headPipeline;

    private @Nullable Instant headPipelineObservedAt;
    private @Nullable Instant reviewersObservedAt;
    private @Nullable Instant discussionsObservedAt;

    private @Nullable Boolean discussionsReadWhole;

    @Enumerated(EnumType.STRING)
    @Column(length = 16)
    private @Nullable UnstoredNotes discussionsUnstoredNotes;

    /** The head whose commits are stored whole. */
    @Column(length = 64)
    private @Nullable String commitsReadHead;

    /** The head whose list of commits GitLab did not give whole. */
    @Column(length = 64)
    private @Nullable String commitsUnlistedHead;

    /** How many issues were in GitLab's whole list of the issues that this closes, stored here or not. */
    private @Nullable Integer closingIssuesListed;

    /** The {@link #closingContent} that the list was read for. */
    @Column(length = 64)
    private @Nullable String closingIssuesReadFor;

    /** The database sets and keeps it. A writer cannot take it back. */
    @Column(nullable = false, insertable = false, updatable = false)
    @ColumnDefault("false")
    private boolean authoredTextErased;

    private @Nullable Instant mergedAt;
    private @Nullable Instant closedAt;
    private @Nullable Instant readWholeAt;
    private @Nullable Instant lastSyncAt;
    private @Nullable Instant deletedAt;

    @ManyToMany
    @JoinTable(
            schema = "gitlab",
            name = "merge_request_assignee",
            joinColumns = @JoinColumn(name = "merge_request_id"),
            foreignKey = @ForeignKey(name = "fk_merge_request_assignee_merge_request"),
            inverseJoinColumns = @JoinColumn(name = "user_id"),
            inverseForeignKey = @ForeignKey(name = "fk_merge_request_assignee_user"))
    @ToString.Exclude
    private Set<ProviderUser> assignees = new HashSet<>();

    @ManyToMany
    @JoinTable(
            schema = "gitlab",
            name = "merge_request_label",
            joinColumns = @JoinColumn(name = "merge_request_id"),
            foreignKey = @ForeignKey(name = "fk_merge_request_label_merge_request"),
            inverseJoinColumns = @JoinColumn(name = "label_id"),
            inverseForeignKey = @ForeignKey(name = "fk_merge_request_label_label"))
    @ToString.Exclude
    private Set<GitLabLabel> labels = new HashSet<>();

    @ManyToMany
    @JoinTable(
            schema = "gitlab",
            name = "merge_request_commit",
            joinColumns = @JoinColumn(name = "merge_request_id"),
            foreignKey = @ForeignKey(name = "fk_merge_request_commit_merge_request"),
            inverseJoinColumns = @JoinColumn(name = "commit_id"),
            inverseForeignKey = @ForeignKey(name = "fk_merge_request_commit_commit"))
    @ToString.Exclude
    private Set<Commit> listedCommits = new HashSet<>();

    /** How many issues GitLab lists for the content of now. Null if nobody read that list to its end. */
    public @Nullable Integer currentClosingIssuesListed() {
        return closingContent().equals(closingIssuesReadFor) ? closingIssuesListed : null;
    }

    /** GitLab finds the issues in the words and in the commits. Another target branch can make it close none. */
    private String closingContent() {
        return new CanonicalDigest()
                .addNullable(headSha)
                .addNullable(targetBranch)
                .addNullable(title)
                .addNullable(description)
                .hex();
    }

    public boolean isOpen() {
        return state != null && state.isOpen();
    }

    public boolean isMerged() {
        return state == State.MERGED;
    }

    /**
     * Whether what Hephaestus received at {@code observedAt} about the reviews is not older than what is stored: the
     * reviewers, one person's approval, or a read of the approvals. If so, it dates the stored reviews. An approval
     * webhook that is processed after a later read of the same reviews then changes nothing, and neither does a read
     * that began before a later webhook. The caller holds the lock on this row.
     */
    public boolean takesReviewSnapshotAt(Instant observedAt) {
        Instant stored = observedAt.truncatedTo(ChronoUnit.MICROS);
        if (reviewersObservedAt != null && stored.isBefore(reviewersObservedAt)) return false;
        reviewersObservedAt = stored;
        return true;
    }

    /**
     * Records what GitLab said at {@code observedAt} about the pipeline of {@code sha}. An older answer than the stored
     * one changes nothing, whichever commit either is about. No status means that the commit has no pipeline.
     *
     * @return whether anything changed
     */
    public boolean observeHeadPipeline(String sha, @Nullable String status, Instant observedAt) {
        Instant stored = observedAt.truncatedTo(ChronoUnit.MICROS);
        if (headPipelineObservedAt != null && stored.isBefore(headPipelineObservedAt)) return false;
        boolean changed = !sha.equals(headPipelineSha)
                || !Objects.equals(status, headPipelineStatus)
                || !stored.equals(headPipelineObservedAt);
        headPipelineSha = sha;
        headPipelineStatus = status;
        headPipelineObservedAt = stored;
        return changed;
    }

    /** Count also the issues outside the selection, so the review can detect incomplete coverage. */
    public void observeClosingIssues(int listed) {
        closingIssuesListed = listed;
        closingIssuesReadFor = closingContent();
    }

    public enum State {
        OPENED,
        CLOSED,
        LOCKED,
        MERGED;

        private static final Logger log = LoggerFactory.getLogger(State.class);

        /** GitLab locks a merge request while it merges it. If the merge fails, it is open again. */
        public boolean isOpen() {
            return this == OPENED || this == LOCKED;
        }

        /** The state that GitLab's {@code word} names. No word, or an unknown one, is an open merge request. */
        public static State of(@Nullable String word) {
            return switch (word == null ? "opened" : word.toLowerCase(Locale.ROOT)) {
                case "opened" -> OPENED;
                case "closed" -> CLOSED;
                case "locked" -> LOCKED;
                case "merged" -> MERGED;
                default -> {
                    log.warn("Unknown state of a GitLab merge request, taken as open");
                    yield OPENED;
                }
            };
        }
    }

    @Converter
    static class StateWord extends GitLabWord<State> {
        StateWord() {
            super(State.class);
        }
    }

    public boolean hasUnstoredNotes() {
        return discussionsUnstoredNotes != null && discussionsUnstoredNotes != UnstoredNotes.NONE;
    }
}
