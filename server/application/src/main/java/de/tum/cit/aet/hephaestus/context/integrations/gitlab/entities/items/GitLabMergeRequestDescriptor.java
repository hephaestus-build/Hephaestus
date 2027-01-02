package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.PullRequestItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEventDefinition;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import java.util.List;
import org.springframework.stereotype.Component;

@Component
public final class GitLabMergeRequestDescriptor extends PullRequestItemDescriptor {
    @Override
    public ItemKind kind() {
        return ScmItemEvents.MERGE_REQUEST;
    }

    @Override
    public List<ItemKind> ancestors() {
        return List.of(ScmItemEvents.PROJECT);
    }

    @Override
    public List<ItemEventDefinition> events() {
        return List.of(
                ScmItemEvents.declare(ScmItemEvents.MERGE_REQUEST_OPENED, "Opened", true, true),
                ScmItemEvents.declare(ScmItemEvents.MERGE_REQUEST_READY, "Marked ready for review", true, true),
                ScmItemEvents.declare(ScmItemEvents.MERGE_REQUEST_SYNCHRONIZED, "New commits pushed", true, true),
                ScmItemEvents.declare(
                        ScmItemEvents.MERGE_REQUEST_CHANGED, "Version changed, fields unknown", false, false),
                ScmItemEvents.declare(ScmItemEvents.MERGE_REQUEST_EDITED, "Title or description edited", false, true),
                ScmItemEvents.declare(
                        ScmItemEvents.MERGE_REQUEST_LINKED_ISSUE_UPDATED, "Linked issue outcome updated", false, false),
                ScmItemEvents.declare(ScmItemEvents.MERGE_REQUEST_REVIEW_REQUESTED, "Review requested", false, false),
                ScmItemEvents.declare(
                        ScmItemEvents.MERGE_REQUEST_REQUEST_REMOVED, "Review request removed", false, false),
                ScmItemEvents.declare(ScmItemEvents.MERGE_REQUEST_MERGED, "Merged", false, true),
                ScmItemEvents.declare(ScmItemEvents.MERGE_REQUEST_CLOSED, "Closed without merging", false, true));
    }
}
