package de.tum.cit.aet.hephaestus.work.integrations.github.pullrequestreviewthread;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.spi.MirroredThreadStateQuery;
import java.util.Collection;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Reads the state of review threads from the pull and merge request mirror. GitHub threads change state by their
 * resolve and unresolve events. GitLab threads change state by a read of the merge request's discussions.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ScmMirroredThreadStateQuery implements MirroredThreadStateQuery {
    private final ReviewThreadStateRepository rows;

    @Override
    @Transactional(readOnly = true)
    public Map<String, Boolean> resolved(long workspaceId, Collection<Long> itemIds, Collection<String> threadRefs) {
        if (itemIds.isEmpty() || threadRefs.isEmpty()) return Map.of();
        return ReviewThreadStates.resolved(rows.states(workspaceId, itemIds, threadRefs).stream()
                .map(row -> new ReviewThreadStates.Stored(row.getThreadRef(), row.isResolved()))
                .toList());
    }
}
