package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.RepositoryItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import org.springframework.stereotype.Component;

@Component
public final class GitLabProjectDescriptor extends RepositoryItemDescriptor {
    @Override
    public ItemKind kind() {
        return ScmItemEvents.PROJECT;
    }
}
