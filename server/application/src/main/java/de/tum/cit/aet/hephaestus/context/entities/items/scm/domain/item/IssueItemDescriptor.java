package de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.capture.IssueContentSource;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.capture.ScmCapturedWork;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.CopyCapability;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEventDefinition;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEvidence;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryReadAccess.Feature;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ReviewCapabilities;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ReviewLimitation;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ReviewStateDimension;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ReviewStateValue;
import de.tum.cit.aet.hephaestus.context.evidence.ReviewPart;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.AboutRole;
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

    /** GitHub gives a comment on the whole item no thread of its own. */
    @Override
    public boolean onItem(String thread) {
        return thread.startsWith("issue:");
    }

    @Override
    public WorkWords words() {
        return new WorkWords("Issue", new Words("issue", "issues"), new Words("entry", "entries"));
    }

    @Override
    public List<ItemEventDefinition> events() {
        return List.of(
                ScmItemEvents.declare(ScmItemEvents.ISSUE_OPENED, "Opened", true, true),
                ScmItemEvents.declare(ScmItemEvents.ISSUE_UPDATED, "Details changed", true, true),
                ScmItemEvents.declare(ScmItemEvents.ISSUE_CLOSED, "Closed", false, true),
                ScmItemEvents.declare(ScmItemEvents.ISSUE_DELETED, "Deleted", false, false));
    }

    @Override
    public Set<AboutRole> roles() {
        return Set.of(AboutRole.AUTHOR, AboutRole.ASSIGNEE);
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
    public ReviewCapabilities reviewCapabilities() {
        return new ReviewCapabilities(
                List.of(new ReviewLimitation(
                        "RUNTIME_BEHAVIOR_NOT_OBSERVED",
                        "Repository evidence does not establish behavior in a deployed runtime.")),
                List.of(new ReviewStateDimension(
                        "state",
                        "State",
                        List.of(new ReviewStateValue("OPEN", "Open"), new ReviewStateValue("CLOSED", "Closed")),
                        Set.of("OPEN", "CLOSED"))),
                Set.of(),
                Set.of());
    }

    @Override
    public List<ReviewPart> reviewParts() {
        return List.of(
                new ReviewPart(IssueContentSource.CORE, "description", "Issue details", false),
                new ReviewPart(IssueContentSource.COMMENTS, "discussion", "Issue comments", true));
    }
}
