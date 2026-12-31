package de.tum.cit.aet.hephaestus.work.integrations.gitlab.sync;

import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabWork;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.issue.GitLabIssue;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.issue.GitLabIssueRepository;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.mergerequest.MergeRequest;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.mergerequest.MergeRequestRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.ListedItemChanges;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.StoredItem;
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
    private final ItemIndexService items;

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
    public Applied applyToIssues(long projectId, ListedItemChanges changes, Instant listedAt) {
        List<GitLabIssue> show =
                changes.show().isEmpty() ? List.of() : issues.lockHiddenBefore(projectId, changes.show(), listedAt);
        show.forEach(issue -> issue.setDeletedAt(null));
        List<GitLabIssue> hide = changes.hide().isEmpty() ? List.of() : issues.lockLive(projectId, changes.hide());
        hide.forEach(issue -> issue.setDeletedAt(listedAt));
        issues.flush();
        refresh(show);
        refresh(hide);
        return new Applied(show.size(), hide.size());
    }

    /** As {@link #applyToIssues}. GitLab counts merge requests on their own, so issue 5 and merge request 5 both exist. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Applied applyToMergeRequests(long projectId, ListedItemChanges changes, Instant listedAt) {
        List<MergeRequest> show = changes.show().isEmpty()
                ? List.of()
                : mergeRequests.lockHiddenBefore(projectId, changes.show(), listedAt);
        show.forEach(mergeRequest -> mergeRequest.setDeletedAt(null));
        List<MergeRequest> hide =
                changes.hide().isEmpty() ? List.of() : mergeRequests.lockLive(projectId, changes.hide());
        hide.forEach(mergeRequest -> mergeRequest.setDeletedAt(listedAt));
        mergeRequests.flush();
        refresh(show);
        refresh(hide);
        return new Applied(show.size(), hide.size());
    }

    private void refresh(List<? extends GitLabWork> changed) {
        if (changed.isEmpty()) return;
        items.refresh(
                changed.getFirst().itemKind(),
                changed.stream().map(GitLabWork::getId).toList());
    }
}
