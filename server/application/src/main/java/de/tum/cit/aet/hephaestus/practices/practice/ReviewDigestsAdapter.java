package de.tum.cit.aet.hephaestus.practices.practice;

import de.tum.cit.aet.hephaestus.practices.contract.PracticeReviewKeys;
import de.tum.cit.aet.hephaestus.practices.contract.ReviewDigests;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionRepository;
import java.util.HashMap;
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
    private final ReviewPracticeFilterRepository filters;

    @Override
    public Set<Long> withCurrentDigest(long workspaceId, Set<Long> versionIds) {
        if (versionIds.isEmpty()) return Set.of();
        return Set.copyOf(filters.versionsWithCurrentDigest(workspaceId, versionIds.toArray(Long[]::new)));
    }

    @Override
    public PracticeReviewKeys reviewKeys(long workspaceId, Set<Long> practiceIds) {
        if (practiceIds.isEmpty()) return new PracticeReviewKeys(Map.of());
        var rows = versions.findReviewDigests(workspaceId, practiceIds);
        var lowest = new HashMap<String, Long>();
        for (var row : rows) lowest.merge(digestOf(row), row.versionId(), Math::min);
        var keys = new HashMap<Long, Long>();
        for (var row : rows) keys.put(row.versionId(), lowest.getOrDefault(digestOf(row), row.versionId()));
        return new PracticeReviewKeys(keys);
    }

    // A version without a digest asks for a review of its own.
    private static String digestOf(PracticeVersionRepository.ReviewDigestRow row) {
        var digest = row.reviewDigest();
        return digest == null ? "version:" + row.versionId() : row.practiceId() + ":" + digest;
    }
}
