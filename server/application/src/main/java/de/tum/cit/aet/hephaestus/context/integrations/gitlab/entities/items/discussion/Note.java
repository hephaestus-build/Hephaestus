package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.discussion;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.common.BaseGitServiceEntity;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUser;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabWork;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.issue.GitLabIssue;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.MergeRequest;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.ForeignKey;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.util.Map;
import java.util.Objects;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.jspecify.annotations.Nullable;

/**
 * A note on exactly one merge request or one issue. A note on a line of the changes carries the place. The
 * discussion is empty until the sync reads it.
 */
@Entity
@Table(
        schema = "gitlab",
        name = "note",
        uniqueConstraints =
                @UniqueConstraint(
                        name = "uq_note",
                        columnNames = {"server_id", "native_id"}))
@Getter
@Setter
@NoArgsConstructor
@ToString(callSuper = true)
public class Note extends BaseGitServiceEntity {

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "merge_request_id", foreignKey = @ForeignKey(name = "fk_note_merge_request"))
    @ToString.Exclude
    private @Nullable MergeRequest mergeRequest;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "issue_id", foreignKey = @ForeignKey(name = "fk_note_issue"))
    @ToString.Exclude
    private @Nullable GitLabIssue issue;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "discussion_id", foreignKey = @ForeignKey(name = "fk_note_discussion"))
    @ToString.Exclude
    private @Nullable Discussion discussion;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "author_id", foreignKey = @ForeignKey(name = "fk_note_author"))
    @ToString.Exclude
    private @Nullable ProviderUser author;

    @Column(columnDefinition = "TEXT")
    private @Nullable String body;

    @Column(columnDefinition = "TEXT")
    private @Nullable String webUrl;

    @Column(length = 64)
    private @Nullable String commitSha;

    @Column(columnDefinition = "TEXT")
    private @Nullable String oldPath;

    @Column(columnDefinition = "TEXT")
    private @Nullable String newPath;

    private @Nullable Integer oldLine;
    private @Nullable Integer newLine;

    /** GitLab's own object of the first and last line, for a note on more than one line. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb")
    private @Nullable Map<String, Object> lineRange;

    /** The database sets and keeps it. A writer cannot take it back. */
    @Column(nullable = false, insertable = false, updatable = false)
    @ColumnDefault("false")
    private boolean authoredTextErased;

    public GitLabWork getWork() {
        return Objects.requireNonNull(mergeRequest != null ? mergeRequest : issue);
    }

    public void setWork(GitLabWork work) {
        if (work instanceof MergeRequest parent) mergeRequest = parent;
        else issue = (GitLabIssue) work;
    }

    /** Whether the note stands on a file of the changes, also when GitLab names no line of it any more. */
    public boolean isOnChanges() {
        return newPath != null || oldPath != null;
    }

    /** The file as the head has it. A file that the merge request deletes has only its old path. */
    public @Nullable String getPath() {
        return newPath != null ? newPath : oldPath;
    }

    /** The line in {@link #getPath()}, or the old line of a note on a removed line. */
    public @Nullable Integer getLine() {
        return newLine != null ? newLine : oldLine;
    }
}
