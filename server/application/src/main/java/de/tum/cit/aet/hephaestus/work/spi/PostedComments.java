package de.tum.cit.aet.hephaestus.work.spi;

import de.tum.cit.aet.hephaestus.work.spi.DeliveredIssueCommentLookup.DeliveredComment;
import java.util.List;

/** References of comments that Hephaestus posted, including comments it has since taken back. */
public interface PostedComments {
    /** Summaries on the items that represent one native issue across its monitoring workspaces. */
    List<DeliveredComment> issueSummaries(List<Long> itemIds);

    /** All recorded comments on this workspace's pull request item. */
    List<DeliveredComment> onPullRequest(long workspaceId, long itemId);

    /** Work confirmed deletion of a comment on this item. The references are exact provider IDs. */
    void removed(long workspaceId, long itemId, List<String> references);
}
