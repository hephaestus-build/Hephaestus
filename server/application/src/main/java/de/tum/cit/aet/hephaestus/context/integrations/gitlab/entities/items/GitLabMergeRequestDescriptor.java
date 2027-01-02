package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.PullRequestItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemEvents;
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
}
