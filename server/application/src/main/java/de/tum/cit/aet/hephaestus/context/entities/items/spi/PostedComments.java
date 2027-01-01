package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.DeliveredIssueCommentLookup.DeliveredComment;
import java.util.List;
import java.util.function.Predicate;

/** References of comments that Hephaestus posted, including comments it has since taken back. */
public interface PostedComments {
    /** Original receipt handles on selected items of one workspace, also after removal. */
    List<DeliveredComment> onWork(long workspaceId, List<Long> itemIds);

    /** Matches answers to comments on one pull request, including commands edited since delivery. */
    Predicate<String> commandAnswers(long workspaceId, String tool, List<Long> commentIds);

    /** Distinct provider handles of comments on this item that have not been taken back. */
    List<String> present(long workspaceId, long itemId);

    /** Work confirmed deletion of a comment on this item. The references are exact provider IDs. */
    void removed(long workspaceId, long itemId, List<String> references);
}
