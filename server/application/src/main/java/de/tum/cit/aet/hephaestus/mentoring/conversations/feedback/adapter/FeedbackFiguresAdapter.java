package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.adapter;

import de.tum.cit.aet.hephaestus.mentoring.conversations.contract.FeedbackFigures;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.FeedbackResolution;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Research receives shared deliveries and the answers of consenting participants, without the words. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class FeedbackFiguresAdapter implements FeedbackFigures {
    private final ResearchFeedbackRepository rows;
    private final OwnerScope owners;

    @Override
    public Optional<ForResearch> forResearch(
            long workspaceId, Set<Long> accounts, Instant from, Instant to, int limit) {
        owners.keepWorkspaceJob(workspaceId);
        var shared = rows.inWindow(workspaceId, accounts.toArray(Long[]::new), from, to, limit + 1L);
        if (shared.size() > limit) return Optional.empty();
        var ids = shared.stream().map(ResearchFeedbackRepository.Shared::id).toArray(UUID[]::new);
        return Optional.of(new ForResearch(
                shared.stream()
                        .map(row -> new FeedbackRow(
                                row.id(),
                                row.reviewId(),
                                row.itemId(),
                                row.developerId(),
                                "ON_WORK",
                                "DELIVERED",
                                null,
                                row.deliveredAt(),
                                row.deliveredAt(),
                                null))
                        .toList(),
                shared.stream()
                        .map(row -> new BasisRow(row.id(), row.checkId(), row.problemId(), 0))
                        .toList(),
                List.of(),
                rows.responses(workspaceId, ids).stream()
                        .map(row -> new ResponseRow(
                                row.getFeedbackId(),
                                FeedbackResolution.DISAGREE.name().equals(row.getResolution())
                                        ? null
                                        : row.getResolution(),
                                row.getUsefulness(),
                                row.getCreatedAt()))
                        .toList()));
    }
}
