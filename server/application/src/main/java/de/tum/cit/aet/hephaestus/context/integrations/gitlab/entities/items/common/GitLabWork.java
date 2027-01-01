package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUser;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.MergeRequest;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.Project;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/** What an issue and a merge request share: people discuss both. */
public interface GitLabWork {
    Long getId();

    Long getServerId();

    Long getNativeId();

    Project getProject();

    int getIid();

    @Nullable
    String getWebUrl();

    @Nullable
    ProviderUser getAuthor();

    @Nullable
    Instant getDeletedAt();

    default ItemKind itemKind() {
        return this instanceof MergeRequest ? ScmItemEvents.MERGE_REQUEST : ScmItemEvents.WORK_ITEM;
    }
}
