package de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item;

import de.tum.cit.aet.hephaestus.context.entities.items.ReviewPart;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.capture.LinkedWorkItemContentSource;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.capture.PullRequestContentSource;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.capture.ScmDiscussionSource;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.CopyCapability;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEventDefinition;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEvidence;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryReadAccess.Feature;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ReviewCapabilities;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ReviewLimitation;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.AboutRole;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Component;

@Component
public class PullRequestReviewItemDescriptor
        implements ItemDescriptor, ItemDescriptor.RepositoryWork, ItemDescriptor.Child {
    @Override
    public List<ItemKind> ancestors() {
        return List.of(ScmItemEvents.PULL_REQUEST, ScmItemEvents.REPOSITORY);
    }

    @Override
    public ItemKind kind() {
        return ScmItemEvents.PULL_REQUEST_REVIEW;
    }

    @Override
    public WorkWords words() {
        return new WorkWords("Review", new Words("review", "reviews"), new Words("file", "files"));
    }

    @Override
    public List<ItemEventDefinition> events() {
        return List.of(
                ScmItemEvents.declare(ScmItemEvents.PULL_REQUEST_REVIEW_SUBMITTED, "Review submitted", true, true));
    }

    @Override
    public Set<AboutRole> roles() {
        return Set.of(AboutRole.REVIEWER);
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
                        "scm.general-review-comments"));
    }

    @Override
    public List<ReviewPart> reviewParts() {
        return PullRequestItemDescriptor.changeParts().stream()
                .filter(part -> part.followFrom().isEmpty())
                .toList();
    }
}
