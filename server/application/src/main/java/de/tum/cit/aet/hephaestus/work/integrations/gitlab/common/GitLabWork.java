package de.tum.cit.aet.hephaestus.work.integrations.gitlab.common;

import de.tum.cit.aet.hephaestus.work.integrations.gitlab.mergerequest.MergeRequest;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.project.Project;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/** What an issue and a merge request share: people discuss both. */
public interface GitLabWork {
    Long getId();

    Long getProviderId();

    Long getNativeId();

    Project getProject();

    int getIid();

    @Nullable
    String getWebUrl();

    @Nullable
    User getAuthor();

    @Nullable
    Instant getDeletedAt();

    default ItemKind itemKind() {
        return this instanceof MergeRequest ? ScmItemEvents.MERGE_REQUEST : ScmItemEvents.WORK_ITEM;
    }
}
