package de.tum.cit.aet.hephaestus.work.scm.domain.item;

import de.tum.cit.aet.hephaestus.work.scm.domain.capture.LinkedWorkItemContentSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.PullRequestContentSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.RepositoryTreeContentSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.ScmDiscussionSource;
import de.tum.cit.aet.hephaestus.work.spi.CopyCapability;
import de.tum.cit.aet.hephaestus.work.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.work.spi.ItemEventDefinition;
import de.tum.cit.aet.hephaestus.work.spi.ItemEvidence;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ReviewCapabilities;
import de.tum.cit.aet.hephaestus.work.spi.ReviewLimitation;
import de.tum.cit.aet.hephaestus.workspaces.spi.AboutRole;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Component;

@Component
public class PullRequestReviewItemDescriptor implements ItemDescriptor {
    @Override
    public ItemKind kind() {
        return ScmItemEvents.PULL_REQUEST_REVIEW;
    }

    @Override
    public WorkWords words() {
        return new WorkWords(
                new Words("pull or merge request review", "pull or merge request reviews"), new Words("file", "files"));
    }

    @Override
    public String displayName() {
        return "Pull or merge request review";
    }

    @Override
    public List<ItemEventDefinition> events() {
        return List.of(ScmEventSources.declare(
                ScmItemEvents.PULL_REQUEST_REVIEW_SUBMITTED,
                "Review submitted",
                Set.of(
                        ScmEventSources.GITHUB_PULL_REQUEST_REVIEW,
                        ScmEventSources.GITLAB_MERGE_REQUEST,
                        ScmEventSources.GITLAB_NOTE),
                true,
                true));
    }

    @Override
    public Set<AboutRole> roles() {
        return Set.of(AboutRole.REVIEWER);
    }

    @Override
    public Set<CopyCapability> copyCapabilities() {
        return Set.of(CopyCapability.SUMMARY, CopyCapability.LINE_NOTE);
    }

    @Override
    public boolean reviewable() {
        return true;
    }

    @Override
    public Set<ItemKind> memberKinds() {
        return Set.of();
    }

    @Override
    public ItemEvidence evidence() {
        // The change and its checks are context for a submitted review.
        return new ItemEvidence(
                "contracts/items/scm/pull_request_review.schema.json",
                PullRequestContentSource.CORE,
                ScmDiscussionSource.PULL_REQUEST,
                Set.of(LinkedWorkItemContentSource.KIND),
                PullRequestItemDescriptor.ORDINARY_GAPS);
    }

    @Override
    public ReviewCapabilities reviewCapabilities() {
        return new ReviewCapabilities(
                List.of(new ReviewLimitation(
                        "RUNTIME_BEHAVIOR_NOT_OBSERVED",
                        "Repository evidence does not establish behavior in a deployed runtime.")),
                List.of(),
                Set.of("CHANGED_PATH", "DIFF_CONTAINS", "HAS_ITEMS"),
                Set.of(
                        "scm.review-threads",
                        "scm.review-decision-bodies",
                        "scm.inline-review-comments",
                        "scm.general-review-comments"),
                Set.of(),
                Set.of(RepositoryTreeContentSource.KIND),
                true);
    }
}
