package de.tum.cit.aet.hephaestus.work.scm.domain.item;

import de.tum.cit.aet.hephaestus.work.scm.domain.capture.IssueContentSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.ScmCapturedWork;
import de.tum.cit.aet.hephaestus.work.spi.CopyCapability;
import de.tum.cit.aet.hephaestus.work.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.work.spi.ItemEventDefinition;
import de.tum.cit.aet.hephaestus.work.spi.ItemEvidence;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ReviewCapabilities;
import de.tum.cit.aet.hephaestus.work.spi.ReviewLimitation;
import de.tum.cit.aet.hephaestus.work.spi.ReviewStateDimension;
import de.tum.cit.aet.hephaestus.work.spi.ReviewStateValue;
import de.tum.cit.aet.hephaestus.workspaces.spi.AboutRole;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;

@Component
public class IssueItemDescriptor implements ItemDescriptor {
    @Override
    public ItemKind kind() {
        return ScmItemEvents.ISSUE;
    }

    @Override
    public WorkWords words() {
        return new WorkWords(new Words("issue", "issues"), new Words("entry", "entries"));
    }

    @Override
    public String displayName() {
        return "Issue";
    }

    @Override
    public List<ItemEventDefinition> events() {
        return List.of(
                ScmEventSources.declare(
                        ScmItemEvents.ISSUE_OPENED,
                        "Opened",
                        Set.of(ScmEventSources.GITHUB_ISSUES, ScmEventSources.GITLAB_ISSUE),
                        true,
                        true),
                ScmEventSources.declare(
                        ScmItemEvents.ISSUE_UPDATED,
                        "Details changed",
                        Set.of(ScmEventSources.GITHUB_ISSUES, ScmEventSources.GITLAB_ISSUE),
                        true,
                        true),
                ScmEventSources.declare(
                        ScmItemEvents.ISSUE_CLOSED,
                        "Closed",
                        Set.of(ScmEventSources.GITHUB_ISSUES, ScmEventSources.GITLAB_ISSUE),
                        false,
                        true),
                ScmEventSources.declare(
                        ScmItemEvents.ISSUE_DELETED,
                        "Deleted",
                        Set.of(ScmEventSources.GITHUB_ISSUES, ScmEventSources.GITLAB_ISSUE),
                        false,
                        false));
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
    public Set<ItemKind> memberKinds() {
        return Set.of();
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
                Set.of(),
                Set.of(),
                Set.of(),
                true);
    }
}
