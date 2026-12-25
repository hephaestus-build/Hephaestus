package de.tum.cit.aet.hephaestus.reviews.adapter;

import de.tum.cit.aet.hephaestus.operations.usage.spi.UsageCount;
import de.tum.cit.aet.hephaestus.operations.usage.spi.UsageCounts;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.LocalDateTime;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * All figures of the public usage page. Reviews counts the delivered feedback of the Mentor too, because the trial and
 * the team filter are on the review.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class UsageCountsAdapter implements UsageCounts {
    private final UsageReleaseRepository counts;

    @Override
    public List<UsageCount> count(LocalDateTime from, LocalDateTime through) {
        return counts.count(from, through);
    }
}
