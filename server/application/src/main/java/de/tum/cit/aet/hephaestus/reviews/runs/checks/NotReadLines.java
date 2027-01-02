package de.tum.cit.aet.hephaestus.reviews.runs.checks;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.NotReadLine;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewPracticeRepository;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Show only omissions from the steps of this check, after authorization. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class NotReadLines {
    private final ReviewPracticeRepository practices;

    public Map<UUID, String> of(long workspaceId, Collection<ReviewCheck> readable) {
        var ids = readable.stream()
                .filter(check -> check.getWorkspaceId() == workspaceId)
                .map(ReviewCheck::getId)
                .collect(Collectors.toSet());
        if (ids.isEmpty()) return Map.of();
        Map<UUID, String> lines = new HashMap<>();
        for (var row : practices.coverage(workspaceId, ids)) {
            var line = NotReadLine.from(row.getClosure());
            if (line != null && ids.contains(row.getCheckId())) lines.put(row.getCheckId(), line);
        }
        return Map.copyOf(lines);
    }
}
