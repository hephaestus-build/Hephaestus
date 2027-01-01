package de.tum.cit.aet.hephaestus.work.integrations.gitlab;

import de.tum.cit.aet.hephaestus.work.scm.domain.item.RepositoryItemDescriptor;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import org.springframework.stereotype.Component;

@Component
public final class GitLabProjectDescriptor extends RepositoryItemDescriptor {
    @Override
    public ItemKind kind() {
        return ScmItemEvents.PROJECT;
    }
}
