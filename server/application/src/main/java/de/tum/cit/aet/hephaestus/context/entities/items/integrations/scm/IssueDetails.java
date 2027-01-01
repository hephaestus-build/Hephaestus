package de.tum.cit.aet.hephaestus.context.entities.items.integrations.scm;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.capture.IssueContentSource;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.capture.ScmCapturedWork;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.capture.ScmDiscussionSource;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmCaptureConsent;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredDiscussion;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredIssue;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredWorkReader;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.DeliveredIssueCommentLookup;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ReviewCommand;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.ArrayList;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.databind.node.ObjectNode;

/** What an issue says besides its own text, as one purpose may read it. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class IssueDetails {
    private final StoredWorkReader stored;
    private final DeliveredIssueCommentLookup deliveries;
    private final ScmCaptureConsent consent;
    private final ItemDescriptorRegistry descriptors;

    /**
     * @param stateReason why the issue was closed, or null if the provider did not tell it
     * @param subIssues null if no count is known
     * @param said the comments, or null if this purpose may not read them
     */
    public record Read(
            @Nullable String stateReason,
            @Nullable String type,
            StoredIssue.@Nullable Children subIssues,
            ChangeDiscussion.@Nullable Said said) {
        /** Without the closing reason and the sub-issues, a reader can say that work is missing that is there. */
        public void describe(ObjectNode record) {
            if (stateReason != null) record.put("state_reason", stateReason);
            if (type != null) record.put("issue_type", type);
            if (subIssues == null) return;
            record.put("sub_issues_total", subIssues.total());
            record.put("sub_issues_completed", subIssues.completed());
            record.put("sub_issues_source", subIssues.source());
        }
    }

    /** The caller has admitted {@code issue} and its connection for this purpose, and holds a transaction. */
    public Read read(
            long workspaceId, StoredIssue issue, IdentityProviderLookup.Provider provider, SourceUsePurpose purpose) {
        return new Read(
                issue.stateReason(),
                issue.type(),
                issue.children(),
                descriptors.isSourceUsePermitted(IssueContentSource.COMMENTS, purpose)
                        ? said(workspaceId, issue, provider)
                        : null);
    }

    private ChangeDiscussion.Said said(long workspaceId, StoredIssue issue, IdentityProviderLookup.Provider provider) {
        long id = issue.work().id();
        List<String> gaps = new ArrayList<>();
        // An issue without this state was never read, so an empty list would claim silence.
        var limitation = stored.discussion(id)
                .orElse(new StoredDiscussion(ScmCapturedWork.DISCUSSION_NOT_READ_WHOLE, true))
                .limitation();
        if (limitation != null) gaps.add(unread(provider, limitation));
        var posted = deliveries.findForIssue(workspaceId, id);
        List<ChangeDiscussion.Comment> read = new ArrayList<>();
        int leftOut = 0;
        for (var comment : stored.messages(id).reversed()) {
            var body = comment.body();
            boolean erased = comment.authoredTextErased();
            // The version of the issue does not count a comment without words either.
            if (posted.contains(comment.nativeId())
                    || ReviewCommand.matches(body)
                    || (!erased && (body == null || body.isBlank()))) continue;
            var at = comment.createdAt();
            var author = comment.author();
            if (at == null || body == null || erased || author == null || !consent.mayRead(author, provider)) {
                leftOut++;
                continue;
            }
            read.add(new ChangeDiscussion.Comment(
                    comment.nativeId(),
                    author.getLogin(),
                    ChangeDiscussion.same(author, issue.work().author()),
                    at,
                    comment.updatedAt(),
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
