package de.tum.cit.aet.hephaestus.work.scm.github.manifest;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.Capabilities;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.Capability;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.spi.CopyCapability;
import de.tum.cit.aet.hephaestus.work.spi.IntegrationManifest;
import de.tum.cit.aet.hephaestus.work.spi.ItemDescriptor;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** Per-kind capability declaration for GitHub. */
@Component
public class GitHubManifest implements IntegrationManifest {

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITHUB;
    }

    @Override
    public String reviewCommitFor(@Nullable String recordedCommit, @Nullable String currentHead) {
        if (recordedCommit == null || recordedCommit.isBlank() || currentHead == null || currentHead.isBlank()) {
            return "UNKNOWN";
        }
        return recordedCommit.equals(currentHead) ? "CURRENT_HEAD" : "OTHER_COMMIT";
    }

    @Override
    public Capabilities capabilities() {
        return new Capabilities(
                Set.of(
                        Capability.WEBHOOK_INGEST,
                        Capability.TOKEN_REFRESH,
                        Capability.FEEDBACK_DELIVERY,
                        Capability.INLINE_FEEDBACK),
                Map.of(Capability.MESSAGING, "Hephaestus answers in comments and sends no other messages on GitHub."));
    }

    @Override
    public ItemDescriptor.Words nameFor(ItemDescriptor descriptor) {
        if (descriptor.kind().equals(ScmItemEvents.PULL_REQUEST))
            return new ItemDescriptor.Words("pull request", "pull requests");
        if (descriptor.kind().equals(ScmItemEvents.PULL_REQUEST_REVIEW))
            return new ItemDescriptor.Words("pull request review", "pull request reviews");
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
                Map.of(
                        ScmItemEvents.PULL_REQUEST,
                        Set.of(
                                ScmItemEvents.PULL_REQUEST_OPENED,
                                ScmItemEvents.PULL_REQUEST_READY,
                                ScmItemEvents.PULL_REQUEST_SYNCHRONIZED,
                                ScmItemEvents.PULL_REQUEST_CHECKS_COMPLETED,
                                ScmItemEvents.PULL_REQUEST_EDITED,
                                ScmItemEvents.PULL_REQUEST_LINKED_ISSUE_UPDATED,
                                ScmItemEvents.PULL_REQUEST_MERGED,
                                ScmItemEvents.PULL_REQUEST_CLOSED),
                        ScmItemEvents.ISSUE,
                        Set.of(ScmItemEvents.ISSUE_OPENED, ScmItemEvents.ISSUE_UPDATED, ScmItemEvents.ISSUE_CLOSED),
                        ScmItemEvents.PULL_REQUEST_REVIEW,
                        Set.of(ScmItemEvents.PULL_REQUEST_REVIEW_SUBMITTED)),
                Map.of(
                        ScmItemEvents.PULL_REQUEST,
                        Set.of(CopyCapability.SUMMARY, CopyCapability.LINE_NOTE),
                        ScmItemEvents.PULL_REQUEST_REVIEW,
                        Set.of(CopyCapability.SUMMARY, CopyCapability.LINE_NOTE)));
    }
}
