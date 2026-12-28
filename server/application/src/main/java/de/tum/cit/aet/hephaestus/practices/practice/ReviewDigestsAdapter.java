package de.tum.cit.aet.hephaestus.practices.practice;

import de.tum.cit.aet.hephaestus.practices.contract.ReviewDigests;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionRepository;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionService;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
@Transactional(readOnly = true)
class ReviewDigestsAdapter implements ReviewDigests {
    private final PracticeVersionRepository versions;
    private final PracticeVersionService service;

    @Override
    public Set<Long> withSameDigest(long workspaceId, long versionId) {
        return Set.copyOf(versions.findWithSameDigest(workspaceId, versionId));
    }

    @Override
    public Map<Long, Set<Long>> sameQuestion(long workspaceId, Set<Long> versionIds) {
        return service.sameQuestion(workspaceId, versionIds);
    }
}
