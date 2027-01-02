package de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item;

import de.tum.cit.aet.hephaestus.context.entities.items.ReviewPart;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceKind;
import de.tum.cit.aet.hephaestus.context.entities.items.evidence.CitationRequirement;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.capture.GeneralReviewCommentContentSource;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.capture.LinkedWorkItemContentSource;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.capture.PullRequestContentSource;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.capture.ReviewThreadContentSource;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.capture.ScmCapturedWork;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.capture.ScmDiscussionSource;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.CopyCapability;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEvidence;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryReadAccess.Feature;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ReviewCapabilities;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ReviewLimitation;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ReviewStateDimension;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ReviewStateValue;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;

@Component
public class PullRequestItemDescriptor implements ItemDescriptor, ItemDescriptor.RepositoryWork, ItemDescriptor.Child {
    @Override
    public List<ItemKind> ancestors() {
        return List.of(ScmItemEvents.REPOSITORY);
    }

    /** A submitted review is captured with the same sources. */
    static final Map<SourceKind, String> ORDINARY_GAPS = Map.of(
            PullRequestContentSource.CORE, PullRequestContentSource.RETAINED_BODY_UNKNOWN,
            PullRequestContentSource.COMMENTS, ScmCapturedWork.DISCUSSION_NOT_READ_WHOLE,
            ReviewThreadContentSource.KIND, ScmCapturedWork.DISCUSSION_NOT_READ_WHOLE,
            GeneralReviewCommentContentSource.KIND, ScmCapturedWork.DISCUSSION_NOT_READ_WHOLE,
            LinkedWorkItemContentSource.KIND, LinkedWorkItemContentSource.NOT_PROVEN_COMPLETE);

    @Override
    public ItemKind kind() {
        return ScmItemEvents.PULL_REQUEST;
    }

    @Override
    public Set<CopyCapability> copyCapabilities() {
        return Set.of(CopyCapability.SUMMARY, CopyCapability.LINE_NOTE, CopyCapability.PRACTICE_PAGE);
    }

    @Override
    public boolean reviewable() {
        return true;
    }

    @Override
    public Set<Feature> repositoryFeatures() {
        return Set.of(Feature.CHANGES, Feature.FILES);
    }

    @Override
    public ItemEvidence evidence() {
        // Checks, linked work and the repository tree are context.
        var sources = new HashSet<>(ScmDiscussionSource.PULL_REQUEST);
        sources.add(PullRequestContentSource.DIFF);
        return new ItemEvidence(
                "contracts/items/scm/pull_request.schema.json",
                PullRequestContentSource.CORE,
                sources,
                Set.of(LinkedWorkItemContentSource.KIND),
                ORDINARY_GAPS);
    }

    @Override
    public ReviewCapabilities reviewCapabilities() {
        return new ReviewCapabilities(
                List.of(new ReviewLimitation(
                        "RUNTIME_BEHAVIOR_NOT_OBSERVED",
                        "Repository evidence does not establish behavior in a deployed runtime.")),
                List.of(
                        new ReviewStateDimension(
                                "draftStatus",
                                "Draft status",
                                List.of(
                                        new ReviewStateValue("DRAFT", "Draft"),
                                        new ReviewStateValue("NOT_DRAFT", "Not draft")),
                                Set.of("NOT_DRAFT")),
                        new ReviewStateDimension(
                                "state",
                                "State",
                                List.of(
                                        new ReviewStateValue("OPEN", "Open"),
                                        new ReviewStateValue("CLOSED", "Closed"),
                                        new ReviewStateValue("MERGED", "Merged")),
                                Set.of("OPEN", "CLOSED", "MERGED"))),
                Set.of("CHANGED_PATH", "DIFF_CONTAINS", "HAS_ITEMS", "MERGED"),
                Set.of(
                        "scm.review-threads",
                        "scm.review-decision-bodies",
                        "scm.inline-review-comments",
                        "scm.general-review-comments"));
    }

    @Override
    public List<ReviewPart> reviewParts() {
        return changeParts();
    }

    static List<ReviewPart> changeParts() {
        return List.of(
                new ReviewPart(PullRequestContentSource.CORE, "text", "Pull request details", false),
                new ReviewPart(PullRequestContentSource.CHECKS, "ci_job", "CI checks and merge status", true),
                new ReviewPart(
                        PullRequestContentSource.DIFF, "changed_file", "Code changes", CitationRequirement.REQUIRED),
                new ReviewPart(PullRequestContentSource.COMMENTS, "comment", "Inline review comments", true),
                RepositoryItemDescriptor.TREE,
                // The tool states this relation about the pull request, so a follow starts at the item.
                ReviewPart.relation(LinkedWorkItemContentSource.KIND, "", "closes", "Linked work items"),
                new ReviewPart(ReviewThreadContentSource.KIND, "review", "Review threads and decisions", true),
                new ReviewPart(GeneralReviewCommentContentSource.KIND, "comment", "General review comments", true));
    }

    @Override
    public Map<SourceKind, String> rest() {
        return Map.of(PullRequestContentSource.CORE, "commit", LinkedWorkItemContentSource.KIND, "mentions");
    }
}
