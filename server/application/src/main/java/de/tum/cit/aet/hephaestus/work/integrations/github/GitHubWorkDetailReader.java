package de.tum.cit.aet.hephaestus.work.integrations.github;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Page;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.activity.overview.ScmWorkDetail;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.GitHubMergeDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.PullRequestDetailDTO;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.MergeStateStatus;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.WorkDetailReader;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class GitHubWorkDetailReader implements WorkDetailReader {
    private final ScmWorkDetail details;

    @Override
    public Optional<HistoryPage> history(
            ItemRef item, long accountId, ProviderReference.Visible reference, @Nullable String revision, Page page) {
        if (!IntegrationKind.GITHUB.name().equals(item.sourceTool())) return Optional.empty();
        return details.history(item, accountId, reference, revision, page);
    }

    @Override
    public Optional<Detail> detail(
            ItemRef item, long accountId, ProviderReference.Visible reference, @Nullable String revision) {
        if (!IntegrationKind.GITHUB.name().equals(item.sourceTool())) return Optional.empty();
        return details.read(item, accountId, reference, revision)
                .map(read -> new Detail(
                        read.history(),
                        read.earlier(),
                        new PullRequestDetailDTO(
                                read.work(),
                                read.body(),
                                read.labels(),
                                read.sourceBranch(),
                                read.targetBranch(),
                                read.checkRuns(),
                                read.changedFiles(),
                                read.additions(),
                                read.deletions(),
                                read.headSha(),
                                read.commitUrl(),
                                read.discussions(),
                                read.changes(),
                                read.commits(),
                                read.assignees(),
                                read.closedAt(),
                                read.closedBy(),
                                merge(read.merge()),
                                read.milestone()),
                        null,
                        null));
    }

    private static @Nullable GitHubMergeDTO merge(ScmWorkDetail.@Nullable Merge merge) {
        return merge == null
                ? null
                : new GitHubMergeDTO(
                        merge.mergedAt(),
                        merge.mergedBy(),
                        merge.mergeCommitSha(),
                        merge.mergeCommitUrl(),
                        merge.mergeable(),
                        merge.mergeStatus() == null ? null : MergeStateStatus.valueOf(merge.mergeStatus()));
    }
}
