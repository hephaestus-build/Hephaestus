package de.tum.cit.aet.hephaestus.work.integrations.gitlab.discussion;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.spi.MirroredThreadStateQuery;
import java.util.Collection;
import java.util.Map;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Whether discussions are resolved, as the last read of the merge request's discussions found them. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class GitLabThreadStateQuery implements MirroredThreadStateQuery {
    private final DiscussionRepository discussions;

    @Override
    @Transactional(readOnly = true)
    public Map<String, Boolean> resolved(long workspaceId, Collection<Long> itemIds, Collection<String> threadRefs) {
        if (itemIds.isEmpty() || threadRefs.isEmpty()) return Map.of();
        return discussions.findStates(workspaceId, itemIds, threadRefs).stream()
                .collect(Collectors.toMap(
                        DiscussionRepository.State::getNativeId, DiscussionRepository.State::isResolved, (a, b) -> a));
    }
}
