package de.tum.cit.aet.hephaestus.reviews.practices.review.report;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.practices.model.Result;
import de.tum.cit.aet.hephaestus.reviews.practices.model.ResultMark;
import de.tum.cit.aet.hephaestus.reviews.practices.result.ResultMarkRepository;
import de.tum.cit.aet.hephaestus.reviews.practices.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.EvidenceAuthorization;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import java.util.Collection;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@Transactional(readOnly = true)
public class ScanEvidencePolicy {
    private final ResultMarkRepository marks;
    private final EvidenceAuthorization authorization;

    // Erasure needs the scan report store at startup. Only a read of scan evidence needs the source adapters.
    public ScanEvidencePolicy(ResultMarkRepository marks, @Lazy EvidenceAuthorization authorization) {
        this.marks = marks;
        this.authorization = authorization;
    }

    public Set<UUID> permitted(Review review, Collection<Result> rows) {
        return permitted(review.getWorkspaceId(), rows);
    }

    public Set<UUID> unmarked(Review review, Collection<Result> rows) {
        if (rows.isEmpty()) return Set.of();
        var marked = marks
                .findByWorkspaceIdAndResultIdInAndRemovedAtIsNull(
                        review.getWorkspaceId(),
                        rows.stream().map(Result::getId).toList())
                .stream()
                .map(ResultMark::getResultId)
                .collect(Collectors.toSet());
        return rows.stream()
                .filter(r -> !marked.contains(r.getId()))
                .map(Result::getId)
                .collect(Collectors.toSet());
    }

    public Set<UUID> permitted(long workspaceId, Collection<Result> rows) {
        return authorization.permitsAll(
                workspaceId, rows.stream().map(Result::facts).toList(), SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW);
    }
}
