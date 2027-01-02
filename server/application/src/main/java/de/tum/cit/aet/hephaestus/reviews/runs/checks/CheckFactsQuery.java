package de.tum.cit.aet.hephaestus.reviews.runs.checks;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.model.CheckFacts;
import de.tum.cit.aet.hephaestus.reviews.checks.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.StoredChecks;
import de.tum.cit.aet.hephaestus.reviews.findings.FindingRepository;
import de.tum.cit.aet.hephaestus.reviews.findings.model.Finding;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The facts of the checks that another module's rows name. {@link #facts} decides neither the audience nor the use of
 * their sources: the caller asks {@link CheckVisibilityPolicy} before it shows any.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(readOnly = true)
@NamedInterface(name = "check", propagate = false)
public class CheckFactsQuery implements StoredChecks {
    private final CheckRepository checks;
    private final FindingRepository findings;

    /** The workspace's checks among {@code ids}, in one read and in no order. */
    public List<CheckFacts> facts(long workspaceId, Collection<UUID> ids) {
        return checks.findByWorkspaceIdAndIdIn(workspaceId, ids).stream()
                .map(ReviewCheck::facts)
                .toList();
    }

    @Override
    public Set<UUID> keepingWords(long workspaceId, Collection<UUID> ids) {
        return Set.copyOf(checks.findStoredIds(workspaceId, ids));
    }

    @Override
    public Map<UUID, List<UUID>> problemIds(long workspaceId, Collection<UUID> checkIds) {
        if (checkIds.isEmpty()) return Map.of();
        return findings.findSeen(workspaceId, checkIds).stream()
                .collect(Collectors.groupingBy(
                        Finding::getCheckId, Collectors.mapping(Finding::requireProblemId, Collectors.toList())));
    }
}
