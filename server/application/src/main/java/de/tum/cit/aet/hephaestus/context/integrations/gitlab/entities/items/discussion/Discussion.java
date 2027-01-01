package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.discussion;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUser;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabWork;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.issue.GitLabIssue;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.MergeRequest;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.ForeignKey;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;
import org.jspecify.annotations.Nullable;

/**
 * A discussion on exactly one merge request or one issue. GitLab's id is empty until the sync reads it, and an
 * issue's discussion has no row before that read.
 */
@Entity
@Table(schema = "gitlab", name = "discussion")
@Getter
@Setter
@NoArgsConstructor
@ToString
public class Discussion {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private long serverId;

    @Column(length = 128)
    private @Nullable String nativeId;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "merge_request_id", foreignKey = @ForeignKey(name = "fk_discussion_merge_request"))
    @ToString.Exclude
    private @Nullable MergeRequest mergeRequest;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "issue_id", foreignKey = @ForeignKey(name = "fk_discussion_issue"))
    @ToString.Exclude
    private @Nullable GitLabIssue issue;

    private @Nullable Boolean resolved;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "resolved_by_id", foreignKey = @ForeignKey(name = "fk_discussion_resolved_by"))
    @ToString.Exclude
    private @Nullable ProviderUser resolvedBy;

    private @Nullable Instant resolvedAt;

    /** When the resolution last changed, by GitLab's clock. An older answer does not replace a newer one. */
    private @Nullable Instant resolutionChangedAt;

    private @Nullable Instant createdAt;
    private @Nullable Instant updatedAt;

    public static Discussion on(GitLabWork work) {
        var discussion = new Discussion();
        discussion.serverId = work.getServerId();
        if (work instanceof MergeRequest parent) discussion.mergeRequest = parent;
        else discussion.issue = (GitLabIssue) work;
        return discussion;
    }
}
