package de.tum.cit.aet.hephaestus.reviews.runs.checks;

import de.tum.cit.aet.hephaestus.context.entities.items.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.CheckFeedQuery;
import de.tum.cit.aet.hephaestus.reviews.checks.CheckQueryFilter;
import de.tum.cit.aet.hephaestus.reviews.checks.PageReadSnapshot;
import de.tum.cit.aet.hephaestus.reviews.checks.QuoteAccess;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.CheckDetailDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CurrentDeveloperLookup;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.EvidenceAuthorization;
import de.tum.cit.aet.hephaestus.reviews.findings.dto.CheckListDTO;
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
public class CheckQueryService {
    private final CurrentDeveloperLookup developer;
    private final CheckReaders readers;
    private final CheckRepository checks;
    private final CheckViewQuery views;
    private final CheckPresentation presentation;
    private final EvidenceAuthorization authorization;
    private final CheckFollowUps followUps;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, timeout = PageReadSnapshot.TIMEOUT_SECONDS)
    public Page<CheckListDTO> listOwnChecks(long workspaceId, CheckFeedQuery query, Pageable page) {
        long developer = this.developer.currentDeveloperIdElseThrow();
        var filter = new CheckQueryFilter(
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
        var rows = checks.list(workspaceId, filter, query.sort(), query.displayableOnly(), page);
        var facts = rows.getContent().stream().map(ReviewCheck::facts).toList();
        var permitted = authorization.permitsAll(workspaceId, facts, SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY);
        var projected = presentation.lists(workspaceId, views.views(workspaceId, facts), permitted);
        return new PageImpl<>(projected, page, rows.getTotalElements());
    }

    /**
     * One check about the reader, or about work that the reader may open now. What followed on a check about the work
     * stays out, because a later check can be about a person.
     */
    @Transactional(propagation = Propagation.NEVER)
    public CheckDetailDTO check(long ws, UUID id) {
        return readers.read(ws, developer.currentDeveloperIdElseThrow(), id, (r, access) -> detail(ws, r, access));
    }

    private CheckDetailDTO detail(long ws, ReviewCheck r, QuoteAccess access) {
        var view = views.views(ws, List.of(r.facts())).getFirst();
        return authorization.asOneRead(ws, () -> {
            boolean permitted = authorization.permits(ws, r, SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY);
            return presentation.detail(
                    r, view, permitted, permitted ? followUps.read(r, view) : CheckFollowUps.Read.EMPTY, access);
        });
    }
}
