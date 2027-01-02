package de.tum.cit.aet.hephaestus.reviews.history.adapter;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.history.contract.Reviews;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ReviewsAdapter implements Reviews {
    private final UsageRepository usage;

    @Override
    public Usage usage() {
        return usage.count();
    }
}
