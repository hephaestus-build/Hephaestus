package de.tum.cit.aet.hephaestus.reviews.runs.checks;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.PageChecks;
import de.tum.cit.aet.hephaestus.reviews.checks.model.CheckFacts;
import de.tum.cit.aet.hephaestus.reviews.checks.model.ReviewCheck;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
class PageChecksService implements PageChecks {
    private final CheckRepository checks;

    @Override
    public List<CheckFacts> later(
            long workspaceId, Collection<Long> developerIds, Collection<Long> practiceIds, Instant from, Instant to) {
        return checks
                .findLaterOpportunities(
                        workspaceId, developerIds.toArray(Long[]::new), practiceIds.toArray(Long[]::new), from, to)
                .stream()
                .map(ReviewCheck::facts)
                .toList();
    }
}
