package de.tum.cit.aet.hephaestus.reviews.adapter;

import de.tum.cit.aet.hephaestus.operations.usage.spi.UsageCount;
import de.tum.cit.aet.hephaestus.operations.usage.spi.UsageCounts;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.LocalDateTime;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** The figures of the public usage page that count reviews and their results. */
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
