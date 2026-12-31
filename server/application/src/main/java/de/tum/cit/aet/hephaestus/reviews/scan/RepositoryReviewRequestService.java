package de.tum.cit.aet.hephaestus.reviews.scan;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.PracticeReviewCoverageService;
import de.tum.cit.aet.hephaestus.reviews.review.report.ProblemComparison;
import de.tum.cit.aet.hephaestus.reviews.scan.dto.RepositoryReviewRequestDTO;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRequest;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewService;
import de.tum.cit.aet.hephaestus.work.spi.ActingItems;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class RepositoryReviewRequestService {
    private final ReviewService service;
    private final JsonMapper json;
    private final ActingItems acting;

    /** Not transactional: the request pins the repository, which fetches its mirror, outside any transaction. */
    public UUID start(long workspaceId, long actorId, UUID key, RepositoryReviewRequestDTO request) {
        long repository = PracticeReviewCoverageService.positiveId(request.repositoryItemId());
        return service.request(ReviewRequest.builder()
                .workspaceId(workspaceId)
                .itemId(acting.of(workspaceId, repository).orElse(repository))
                .kind(ReviewKind.SCAN)
                .origin(ReviewOrigin.REQUEST)
                .requestedById(actorId)
                .budgetUsd(request.budgetUsd())
                .requestKey(key)
                .requestDigest(digest(repository, request))
                .practiceIds(List.of())
                .build());
    }

    private String digest(long repository, RepositoryReviewRequestDTO request) {
        var body = json.createObjectNode();
        body.put("repositoryItemId", Long.toString(repository));
        body.put("budgetUsd", request.budgetUsd().stripTrailingZeros().toPlainString());
        return ProblemComparison.sha256(json.writeValueAsString(body));
    }
}
