package de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item;

import de.tum.cit.aet.hephaestus.context.entities.items.ReviewPart;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.capture.IssueContentSource;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.capture.ScmCapturedWork;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.CopyCapability;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEvidence;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryReadAccess.Feature;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;

@Component
public class IssueItemDescriptor implements ItemDescriptor, ItemDescriptor.RepositoryWork, ItemDescriptor.Child {
    @Override
    public List<ItemKind> ancestors() {
        return List.of(ScmItemEvents.REPOSITORY);
    }

    @Override
    public ItemKind kind() {
        return ScmItemEvents.ISSUE;
    }

    @Override
    public Set<CopyCapability> copyCapabilities() {
        // ADR 0121 decision 3: an issue gets no copy on the work, so it takes no summary and no line note.
        return Set.of(CopyCapability.PRACTICE_PAGE, CopyCapability.CONVERSATION);
    }

    @Override
    public boolean reviewable() {
        return true;
    }

    @Override
    public Set<Feature> repositoryFeatures() {
        return Set.of(Feature.ISSUES);
    }

    @Override
    public ItemEvidence evidence() {
        return new ItemEvidence(
                "contracts/items/scm/issue.schema.json",
                IssueContentSource.CORE,
                Set.of(IssueContentSource.COMMENTS),
                Set.of(),
                Map.of(IssueContentSource.COMMENTS, ScmCapturedWork.DISCUSSION_NOT_READ_WHOLE));
    }

    @Override
    public List<ReviewPart> reviewParts() {
        return List.of(
                new ReviewPart(IssueContentSource.CORE, "text", "Issue details", false),
                new ReviewPart(IssueContentSource.COMMENTS, "comment", "Issue comments", true));
    }
}
