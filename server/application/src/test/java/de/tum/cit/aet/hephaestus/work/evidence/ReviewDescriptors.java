package de.tum.cit.aet.hephaestus.work.evidence;

import de.tum.cit.aet.hephaestus.work.chat.item.ThreadItemDescriptor;
import de.tum.cit.aet.hephaestus.work.docs.item.DocumentItemDescriptor;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabMergeRequestDescriptor;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabProjectDescriptor;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabWorkItemDescriptor;
import de.tum.cit.aet.hephaestus.work.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.IssueItemDescriptor;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.PullRequestItemDescriptor;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.PullRequestReviewItemDescriptor;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.RepositoryItemDescriptor;
import de.tum.cit.aet.hephaestus.work.submission.adapter.CapturedBoardDescriptor;
import java.util.List;

public final class ReviewDescriptors {
    private ReviewDescriptors() {}

    public static ItemDescriptorRegistry all() {
        return new ItemDescriptorRegistry(List.of(
                new PullRequestItemDescriptor(),
                new PullRequestReviewItemDescriptor(),
                new IssueItemDescriptor(),
                new RepositoryItemDescriptor(),
                new GitLabMergeRequestDescriptor(),
                new GitLabWorkItemDescriptor(),
                new GitLabProjectDescriptor(),
                new ThreadItemDescriptor(),
                new DocumentItemDescriptor(),
                new CapturedBoardDescriptor()));
    }
}
