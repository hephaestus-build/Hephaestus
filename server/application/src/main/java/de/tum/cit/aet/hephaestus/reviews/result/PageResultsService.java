package de.tum.cit.aet.hephaestus.reviews.result;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.model.ResultFacts;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
class PageResultsService implements PageResults {
    private final ResultRepository results;

    @Override
    public List<ResultFacts> later(
            long workspaceId, Collection<Long> developerIds, Collection<Long> practiceIds, Instant from, Instant to) {
        return results
                .findLaterOpportunities(
                        workspaceId, developerIds.toArray(Long[]::new), practiceIds.toArray(Long[]::new), from, to)
                .stream()
                .map(Result::facts)
                .toList();
    }
}
