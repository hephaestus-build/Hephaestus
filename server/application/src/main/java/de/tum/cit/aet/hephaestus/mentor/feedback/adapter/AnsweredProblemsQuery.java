package de.tum.cit.aet.hephaestus.mentor.feedback.adapter;

import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackBasisRepository;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackBasisRepository.AnsweredProblem;
import de.tum.cit.aet.hephaestus.mentor.spi.ProblemAnswers;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.spi.AnsweredProblems;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackResolution;
import java.time.Instant;
import java.util.Collection;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class AnsweredProblemsQuery implements AnsweredProblems, ProblemAnswers {
    private final FeedbackBasisRepository basis;

    @Override
    @Transactional(readOnly = true)
    public Set<UUID> answered(
            long workspaceId, long developerId, Collection<UUID> problemIds, Instant asOf, UUID reviewId) {
        return find(workspaceId, developerId, problemIds, asOf, reviewId).keySet();
    }

    @Override
    @Transactional(readOnly = true)
    public Map<UUID, FeedbackResolution> answeredNow(long workspaceId, long developerId, Collection<UUID> problemIds) {
        return find(workspaceId, developerId, problemIds, Instant.now(), null);
    }

    private Map<UUID, FeedbackResolution> find(
            long workspaceId, long developerId, Collection<UUID> problemIds, Instant asOf, @Nullable UUID reviewId) {
        if (problemIds.isEmpty()) return Map.of();
        return basis.findAnsweredProblems(workspaceId, developerId, problemIds, asOf, reviewId).stream()
                .collect(Collectors.toUnmodifiableMap(AnsweredProblem::getProblemId, AnsweredProblem::getResolution));
    }
}
