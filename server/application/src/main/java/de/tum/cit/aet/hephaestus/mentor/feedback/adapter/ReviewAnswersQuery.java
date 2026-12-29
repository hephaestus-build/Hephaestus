package de.tum.cit.aet.hephaestus.mentor.feedback.adapter;

import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackQueryRepository;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAnswers;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ReviewAnswersQuery implements ReviewAnswers {
    private final FeedbackQueryRepository queries;

    @Override
    public List<Link> matching(long workspaceId, Collection<UUID> resultIds, String signal, int limit) {
        return queries.matchingAnswers(workspaceId, resultIds, signal, limit);
    }
}
