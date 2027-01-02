package de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.PullRequestItems;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Finds a workspace's canonical item for a mirrored pull or merge request. */
@Component
@RequiredArgsConstructor
public class ScmPullRequestItems implements PullRequestItems {
    private final ScmItemQueryRepository items;

    @Override
    public Optional<ItemRef> find(long workspaceId, long connectionId, long pullRequestId) {
        return items.work(
                        workspaceId,
                        connectionId,
                        List.of("github.pull_request", "gitlab.merge_request"),
                        pullRequestId)
                .map(ScmItemQueryRepository.Selection::item);
    }
}
