package de.tum.cit.aet.hephaestus.work.spi;

import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.Activity;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.Reader;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.RecentWork;
import java.time.Instant;
import java.util.List;

/** The part of {@link ToolOwnWork} that counts and lists the developer's work. */
interface ToolOwnWorkLists {
    ConversationUserCounts counts(long workspaceId, Reader reader, Instant twoWeeksAgo, Instant weekAgo, Instant now);

    /** Open issues assigned to the developer, newest first. */
    List<ConversationWorkQuery.AssignedIssue> assignedOpenIssues(long workspaceId, Reader reader);

    /** Open changes, no drafts, that ask the developer directly for a review they still owe, newest first. */
    List<ConversationWorkQuery.RequestedReview> pendingReviewRequests(long workspaceId, Reader reader);

    /** The changes that the developer wrote, latest update first. */
    List<RecentWork> recentChanges(long workspaceId, Reader reader, int limit);

    /** The issues that the developer wrote, latest update first. */
    List<RecentWork> recentIssues(long workspaceId, Reader reader, int limit);

    /** What the developer did since {@code since}, each list newest first. */
    Activity activity(long workspaceId, Reader reader, Instant since, int workLimit, int rowLimit);
}
