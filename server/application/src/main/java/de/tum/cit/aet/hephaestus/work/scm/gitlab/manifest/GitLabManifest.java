package de.tum.cit.aet.hephaestus.work.scm.gitlab.manifest;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.Capabilities;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.Capability;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.spi.CopyCapability;
import de.tum.cit.aet.hephaestus.work.spi.IntegrationManifest;
import de.tum.cit.aet.hephaestus.work.spi.ItemDescriptor;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * What the GitLab adapter can do. GitLab is opt-in, but its manifest stays registered either way, so that a workspace
 * can be told that connecting GitLab would wake a dormant practice.
 */
@Component
public class GitLabManifest implements IntegrationManifest {

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITLAB;
    }

    @Override
    public Capabilities capabilities() {
        return new Capabilities(
                Set.of(
                        Capability.WEBHOOK_INGEST,
                        Capability.TOKEN_REFRESH,
                        Capability.FEEDBACK_DELIVERY,
                        Capability.INLINE_FEEDBACK),
                Map.of(Capability.MESSAGING, "Hephaestus answers in comments and sends no other messages on GitLab."));
    }

    @Override
    public ItemDescriptor.Words nameFor(ItemDescriptor descriptor) {
        if (descriptor.kind().equals(ScmItemEvents.PULL_REQUEST))
            return new ItemDescriptor.Words("merge request", "merge requests");
        if (descriptor.kind().equals(ScmItemEvents.PULL_REQUEST_REVIEW))
            return new ItemDescriptor.Words("merge request review", "merge request reviews");
        return IntegrationManifest.super.nameFor(descriptor);
    }

    @Override
    public ReviewContribution reviewContribution() {
        return new ReviewContribution(
                Set.of(
                        ScmItemEvents.PULL_REQUEST,
                        ScmItemEvents.PULL_REQUEST_REVIEW,
                        ScmItemEvents.ISSUE,
                        ScmItemEvents.REPOSITORY,
                        ScmItemEvents.FILE),
                Map.ofEntries(
                        Map.entry(ScmItemEvents.PULL_REQUEST_OPENED, Set.of("merge_request")),
                        Map.entry(ScmItemEvents.PULL_REQUEST_READY, Set.of("merge_request")),
                        Map.entry(ScmItemEvents.PULL_REQUEST_SYNCHRONIZED, Set.of("merge_request")),
                        Map.entry(ScmItemEvents.PULL_REQUEST_EDITED, Set.of("merge_request")),
                        Map.entry(ScmItemEvents.PULL_REQUEST_LINKED_ISSUE_UPDATED, Set.of("issue", "merge_request")),
                        Map.entry(ScmItemEvents.PULL_REQUEST_MERGED, Set.of("merge_request")),
                        Map.entry(ScmItemEvents.PULL_REQUEST_CLOSED, Set.of("merge_request")),
                        Map.entry(ScmItemEvents.ISSUE_OPENED, Set.of("issue")),
                        Map.entry(ScmItemEvents.ISSUE_UPDATED, Set.of("issue")),
                        Map.entry(ScmItemEvents.ISSUE_CLOSED, Set.of("issue")),
                        // Only a comment on a diff line has a version: GitLab does not name the commit of an approval.
                        Map.entry(ScmItemEvents.PULL_REQUEST_REVIEW_SUBMITTED, Set.of("merge_request", "note"))),
                Map.of(
                        ScmItemEvents.PULL_REQUEST,
                        Set.of(CopyCapability.SUMMARY, CopyCapability.LINE_NOTE),
                        ScmItemEvents.PULL_REQUEST_REVIEW,
                        Set.of(CopyCapability.SUMMARY, CopyCapability.LINE_NOTE)));
    }
}
