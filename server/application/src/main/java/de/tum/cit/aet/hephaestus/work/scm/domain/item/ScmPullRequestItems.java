package de.tum.cit.aet.hephaestus.work.scm.domain.item;

import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Component;

/** Finds a workspace's canonical item for a mirrored pull or merge request. */
@Component
@NamedInterface(name = "items", propagate = false)
@RequiredArgsConstructor
public class ScmPullRequestItems {
    private final ItemIndexService items;

    public Optional<ItemRef> find(long workspaceId, long pullRequestId) {
        return items.findSource(workspaceId, ScmItemEvents.PULL_REQUEST.value(), pullRequestId);
    }
}
