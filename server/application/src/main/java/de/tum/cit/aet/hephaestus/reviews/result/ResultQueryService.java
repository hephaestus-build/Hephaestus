package de.tum.cit.aet.hephaestus.reviews.result;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.result.dto.ResultDetailDTO;
import de.tum.cit.aet.hephaestus.reviews.result.dto.ResultListDTO;
import de.tum.cit.aet.hephaestus.reviews.spi.CurrentDeveloperLookup;
import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceAuthorization;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ResultQueryService {
    private final CurrentDeveloperLookup developer;
    private final ResultReaders readers;
    private final ResultRepository results;
    private final ResultViewQuery views;
    private final ResultPresentation presentation;
    private final EvidenceAuthorization authorization;
    private final ResultFollowUps followUps;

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

    /**
     * One result about the reader, or about work that the reader may open now. What followed on a result about the work
     * stays out, because a later result can be about a person.
     */
    @Transactional(propagation = Propagation.NEVER)
    public ResultDetailDTO result(long ws, UUID id) {
        return readers.read(ws, developer.currentDeveloperIdElseThrow(), id, (r, access) -> detail(ws, r, access));
    }

    private ResultDetailDTO detail(long ws, Result r, QuoteAccess access) {
        var view = views.views(ws, List.of(r.facts())).getFirst();
        return authorization.asOneRead(ws, () -> {
            boolean permitted = authorization.permits(ws, r, SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY);
            return presentation.detail(
                    r, view, permitted, permitted ? followUps.read(r, view) : ResultFollowUps.Read.EMPTY, access);
        });
    }
}
