package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import java.util.Optional;

/** A workspace's indexed work for a mirrored pull or merge request. */
public interface PullRequestItems {
    Optional<ItemRef> find(long workspaceId, long connectionId, long pullRequestId);
}
