package de.tum.cit.aet.hephaestus.work.integrations.scm;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.evidence.ClasspathSourceCatalogRegistry;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.IssueContentSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.ScmDiscussionSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.IssueProgress;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.issuecomment.IssueCommentRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmCaptureConsent;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.spi.DeliveredIssueCommentLookup;
import de.tum.cit.aet.hephaestus.work.spi.ReviewCommand;
import java.util.ArrayList;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Component;
import tools.jackson.databind.node.ObjectNode;

/** What an issue says besides its own text, as one purpose may read it. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class IssueDetails {
    private final IssueRepository issues;
    private final IssueCommentRepository comments;
    private final DeliveredIssueCommentLookup deliveries;
    private final IssueContentSource content;
    private final ScmCaptureConsent consent;
    private final ClasspathSourceCatalogRegistry catalog;

    /**
     * @param stateReason why the issue was closed, or null if the provider did not tell it
     * @param said the comments, or null if this purpose may not read them
     */
    public record Read(
            Issue.@Nullable StateReason stateReason,
            @Nullable String type,
            IssueProgress subIssues,
            ChangeDiscussion.@Nullable Said said) {
        /** Without the closing reason and the sub-issues, a reader can say that work is missing that is there. */
        public void describe(ObjectNode record) {
            if (stateReason != null) record.put("state_reason", stateReason.name());
            if (type != null) record.put("issue_type", type);
            if (subIssues.source() == null) return;
            record.put("sub_issues_total", subIssues.total());
            record.put("sub_issues_completed", subIssues.completed());
            record.put("sub_issues_source", subIssues.source());
        }
    }

    /** The caller has admitted {@code issue} and its connection for this purpose, and holds a transaction. */
    public Read read(
            Issue issue, IdentityProviderLookup.Provider provider, IntegrationKind kind, SourceUsePurpose purpose) {
        var type = issue.getIssueType();
        var children = issue.getSubIssuesTotal() == null || issue.getSubIssuesCompleted() == null
                ? issues.countChildrenByParentIssueId(issue.getId(), Issue.State.CLOSED)
                : null;
        return new Read(
                issue.getStateReason(),
                type == null ? null : type.getName(),
                IssueProgress.of(issue, children),
                catalog.isSourceUsePermitted(IssueContentSource.COMMENTS, purpose)
                        ? said(issue, provider, kind)
                        : null);
    }

    private ChangeDiscussion.Said said(Issue issue, IdentityProviderLookup.Provider provider, IntegrationKind kind) {
        List<String> gaps = new ArrayList<>();
        var limitation = ScmDiscussionSource.limitation(
                kind, content.commentsComplete(issue), issue.getDiscussionUnstoredNotes());
        if (limitation != null) gaps.add(unread(provider, limitation));
        var posted = deliveries.findForIssue(issue.getId(), ScmItemEvents.ISSUE);
        List<ChangeDiscussion.Comment> read = new ArrayList<>();
        int leftOut = 0;
        for (var comment : comments.findRecentByIssueIdWithAuthor(issue.getId(), Pageable.unpaged())
                .reversed()) {
            var body = comment.getBody();
            boolean erased = comment.isAuthoredTextErased();
            // The version of the issue does not count a comment without words either.
            if (posted.contains(comment.getNativeId())
                    || ReviewCommand.matches(body)
                    || (!erased && (body == null || body.isBlank()))) continue;
            var at = comment.getCreatedAt();
            var author = comment.getAuthor();
            if (at == null || body == null || erased || author == null || !consent.mayRead(author, provider)) {
                leftOut++;
                continue;
            }
            read.add(new ChangeDiscussion.Comment(
                    comment.getNativeId(),
                    author.getLogin(),
                    ChangeDiscussion.same(author, issue.getAuthor()),
                    at,
                    comment.getUpdatedAt(),
                    body,
                    new PersonIdentity(provider.id(), Long.toString(author.getNativeId()), null)));
        }
        if (leftOut > 0) gaps.add(ChangeDiscussion.withheld(leftOut, "comment"));
        return new ChangeDiscussion.Said(
                List.of(), List.of(), read, new ChangeDiscussion.Gaps(List.of(), gaps), List.of());
    }

    private static String unread(IdentityProviderLookup.Provider provider, String limitation) {
        if (limitation.equals(ScmDiscussionSource.Outcome.INTERNAL_NOTE.name()))
            return "Internal notes that Hephaestus may not read";
        if (limitation.equals(ScmDiscussionSource.Outcome.NOTE_NOT_STORED.name()))
            return "Comments that Hephaestus could not store";
        return "Comments that " + provider.type().displayName() + " has not yet returned to Hephaestus";
    }
}
