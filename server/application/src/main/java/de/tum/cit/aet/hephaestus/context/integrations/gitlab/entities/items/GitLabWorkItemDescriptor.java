package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.IssueItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEventDefinition;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import java.util.List;
import org.springframework.stereotype.Component;

@Component
public final class GitLabWorkItemDescriptor extends IssueItemDescriptor {
    @Override
    public ItemKind kind() {
        return ScmItemEvents.WORK_ITEM;
    }

    @Override
    public List<ItemKind> ancestors() {
        return List.of(ScmItemEvents.PROJECT);
    }

    @Override
    public List<ItemEventDefinition> events() {
        return List.of(
                ScmItemEvents.declare(ScmItemEvents.WORK_ITEM_OPENED, "Opened", true, true),
                ScmItemEvents.declare(ScmItemEvents.WORK_ITEM_UPDATED, "Details changed", true, true),
                ScmItemEvents.declare(ScmItemEvents.WORK_ITEM_CLOSED, "Closed", false, true),
                ScmItemEvents.declare(ScmItemEvents.WORK_ITEM_DELETED, "Deleted", false, false));
    }
}
