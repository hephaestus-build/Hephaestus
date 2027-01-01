package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.common.CommentRead;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubTimelineRecorder;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHIssueConnection;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.dto.IssueWithComments;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issuecomment.GitHubIssueCommentProcessor;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Stores the pages of issues that the sync and the history read. */
@Component
@RequiredArgsConstructor
public class GitHubIssuePages {

    private final GitHubIssueProcessor issueProcessor;
    private final GitHubTimelineRecorder timelines;
    private final GitHubIssueCommentProcessor commentProcessor;

    /** An issue whose comments go on after the page, and where they go on. */
    public record OpenComments(Issue issue, String cursor) {}

    /**
     * @param lowest  the lowest number stored, or 0
     * @param highest the highest number stored, or 0
     */
    public record Stored(int issues, int comments, int lowest, int highest, List<OpenComments> open) {}

    /** Stores a page. The caller runs it in its fenced write, where the history also saves its cursor. */
    public Stored store(GHIssueConnection connection, ProcessingContext context) {
        int issues = 0;
        int comments = 0;
        int lowest = Integer.MAX_VALUE;
        int highest = 0;
        List<OpenComments> open = new ArrayList<>();
        for (var node : connection.getNodes()) {
            var read = IssueWithComments.fromIssue(node);
            if (read == null || read.issue() == null) continue;
            Issue issue = issueProcessor.process(read.issue(), context);
            if (issue == null) continue;
            timelines.record(issue, read.timeline(), context);
            issues++;
            lowest = Math.min(lowest, issue.getNumber());
            highest = Math.max(highest, issue.getNumber());
            var embedded = read.embeddedComments();
            for (var comment : embedded.comments()) {
                if (commentProcessor.process(comment, issue.getNumber(), context, CommentRead.UNCONFIRMED) != null)
                    comments++;
            }
            if (embedded.needsPagination())
                open.add(new OpenComments(issue, Objects.requireNonNull(embedded.endCursor())));
        }
        return new Stored(issues, comments, issues == 0 ? 0 : lowest, highest, open);
    }
}
