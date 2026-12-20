package de.tum.cit.aet.hephaestus.mentor.feedback.adapter;

import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackBasisRepository;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.spi.AnsweredProblems;
import java.time.Instant;
import java.util.Collection;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class AnsweredProblemsQuery implements AnsweredProblems {
    private final FeedbackBasisRepository basis;

    @Override
    @Transactional(readOnly = true)
    public Set<UUID> answered(
            long workspaceId, long developerId, Collection<UUID> problemIds, Instant asOf, UUID reviewId) {
        return problemIds.isEmpty()
                ? Set.of()
                : Set.copyOf(basis.findAnsweredProblems(workspaceId, developerId, problemIds, asOf, reviewId));
    }
}
