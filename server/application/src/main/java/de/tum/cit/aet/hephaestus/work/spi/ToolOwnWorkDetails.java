package de.tum.cit.aet.hephaestus.work.spi;

import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.Change;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.ChangeContent;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.ClosingIssue;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.Comment;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.IssueDetail;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.IssueLimits;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.Reader;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.Review;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.ThreadComment;
import java.util.List;
import java.util.Optional;

/** The part of {@link ToolOwnWork} that reads one issue, or a change and its discussion. */
interface ToolOwnWorkDetails {
    /** An issue that the developer wrote or is assigned to, in any state. */
    Optional<IssueDetail> issue(long workspaceId, Reader reader, long issueId, IssueLimits limits);

    /** The developer's open changes with readable code, latest update first. */
    List<Change> openChanges(long workspaceId, Reader reader, int limit);

    /** A change with readable code that the developer wrote, in any state. */
    Optional<Change> change(long workspaceId, Reader reader, long changeId);

    // The reads below take the id of a change that openChanges or change returned for the reader.

    /** The submitted reviews. The first one of each reviewer is the one that counts. */
    List<Review> latestReviews(Reader reader, long changeId, int limit);

    /** One page of the general comments, newest first. */
    List<Comment> comments(long changeId, int page, int size);

    /** One page of the comments in the code, a thread at a time: unresolved threads first, each thread oldest first. */
    List<ThreadComment> threadComments(Reader reader, long changeId, int page, int size);

    /** The issues of the change's repository that the tool records it closes, lowest number first. */
    List<ClosingIssue> closingIssues(long workspaceId, Reader reader, long changeId, int limit);

    /** Who the change waits for and what it changes. */
    ChangeContent content(long workspaceId, Reader reader, long changeId, int commitLimit, int fileLimit);
}
