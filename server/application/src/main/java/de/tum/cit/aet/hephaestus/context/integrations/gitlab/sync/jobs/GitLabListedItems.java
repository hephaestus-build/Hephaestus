package de.tum.cit.aet.hephaestus.context.integrations.gitlab.sync.jobs;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.issue.ListedItemChanges;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.issue.StoredItem;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.issue.GitLabIssue;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.issue.GitLabIssueRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.MergeRequest;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.MergeRequestRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.Project;
import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Hides the stored issues and merge requests that a complete list of GitLab does not name, and shows those it names. */
@Component
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true", matchIfMissing = false)
@RequiredArgsConstructor
public class GitLabListedItems {
    private final GitLabIssueRepository issues;
    private final MergeRequestRepository mergeRequests;

    /** How many rows a list showed again, and how many it hid. */
    public record Applied(int shown, int hidden) {}

    public List<StoredItem> issues(long projectId) {
        return issues.findStored(projectId);
    }

    public List<StoredItem> mergeRequests(long projectId) {
        return mergeRequests.findStored(projectId);
    }

    /**
     * @param listedAt when the list started. A hidden row takes it as its time, because a late event is compared with
     *     it. A row that something hid later stays hidden.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Applied applyToIssues(Project project, ListedItemChanges changes, Instant listedAt) {
        List<GitLabIssue> show = changes.show().isEmpty()
                ? List.of()
                : issues.lockHiddenBefore(project.getId(), project.getServerId(), changes.show(), listedAt);
        show.forEach(issue -> issue.setDeletedAt(null));
        List<GitLabIssue> hide =
                changes.hide().isEmpty() ? List.of() : issues.lockLive(project.getId(), changes.hide());
        hide.forEach(issue -> issue.setDeletedAt(listedAt));
        issues.flush();
        return new Applied(show.size(), hide.size());
    }

    /** As {@link #applyToIssues}. GitLab counts merge requests on their own, so issue 5 and merge request 5 both exist. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Applied applyToMergeRequests(Project project, ListedItemChanges changes, Instant listedAt) {
        List<MergeRequest> show = changes.show().isEmpty()
                ? List.of()
                : mergeRequests.lockHiddenBefore(project.getId(), project.getServerId(), changes.show(), listedAt);
        show.forEach(mergeRequest -> mergeRequest.setDeletedAt(null));
        List<MergeRequest> hide =
                changes.hide().isEmpty() ? List.of() : mergeRequests.lockLive(project.getId(), changes.hide());
        hide.forEach(mergeRequest -> mergeRequest.setDeletedAt(listedAt));
        mergeRequests.flush();
        return new Applied(show.size(), hide.size());
    }
}
