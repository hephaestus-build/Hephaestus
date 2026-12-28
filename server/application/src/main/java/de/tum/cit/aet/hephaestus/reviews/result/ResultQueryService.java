package de.tum.cit.aet.hephaestus.reviews.result;

import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.result.dto.ResultDetailDTO;
import de.tum.cit.aet.hephaestus.reviews.result.dto.ResultListDTO;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewLiveQueryService;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewSummaryQueryService;
import de.tum.cit.aet.hephaestus.reviews.spi.CurrentDeveloperLookup;
import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceAuthorization;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ResultQueryService {
    private final CurrentDeveloperLookup developer;
    private final ResultRepository results;
    private final ResultViewQuery views;
    private final ResultPresentation presentation;
    private final EvidenceAuthorization authorization;
    private final ReviewLiveQueryService live;
    private final ReviewSummaryQueryService reviews;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, timeout = PageReadSnapshot.TIMEOUT_SECONDS)
    public Page<ResultListDTO> listOwnResults(long workspaceId, ResultFeedQuery query, Pageable page) {
        long developer = this.developer.currentDeveloperIdElseThrow();
        var filter = new ResultQueryFilter(
                null,
                query.itemId(),
                query.itemKind(),
                query.practiceSlug(),
                query.groupSlug(),
                developer,
                query.outcome() == null ? null : List.of(query.outcome()),
                query.severities(),
                null,
                null,
                null,
                null,
                null);
        var rows = results.list(workspaceId, filter, query.sort(), query.displayableOnly(), page);
        var facts = rows.getContent().stream().map(Result::facts).toList();
        var permitted = authorization.permitsAll(workspaceId, facts, SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY);
        var projected = presentation.lists(workspaceId, views.views(workspaceId, facts), permitted);
        return new PageImpl<>(projected, page, rows.getTotalElements());
    }

    public ResultDetailDTO ownResult(long ws, UUID id) {
        long developer = this.developer.currentDeveloperIdElseThrow();
        var r = results.findShown(id, ws)
                .filter(row -> Objects.equals(row.getDeveloperId(), developer)
                        || (row.getDeveloperId() == null
                                && live
                                        .workResults(
                                                ws, reviews.require(ws, row.getReviewId()), row.getItemId(), developer)
                                        .stream()
                                        .anyMatch(answer -> answer.getId().equals(id))))
                .orElseThrow(() -> new EntityNotFoundException("Result", id.toString()));
        return presentation.detail(
                r,
                views.views(ws, List.of(r.facts())).getFirst(),
                authorization.permits(ws, r, SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY));
    }
}
