package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewedAuthors;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ReviewedAuthorsQuery implements ReviewedAuthors {
    private final ReviewRepository reviews;

    @Override
    @Transactional(readOnly = true, propagation = Propagation.MANDATORY)
    public Set<Long> of(long workspaceId, long itemId) {
        return reviews.authorsOn(workspaceId, itemId);
    }
}
