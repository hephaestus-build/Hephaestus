package de.tum.cit.aet.hephaestus.reviews.agent.context.providers;

import de.tum.cit.aet.hephaestus.agentruns.context.HistoryCopies;
import de.tum.cit.aet.hephaestus.agentruns.context.HistoryCopy;
import de.tum.cit.aet.hephaestus.agentruns.practices.spi.HistoryCustodyQuery;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ResultHistoryEntry;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ResultHistoryQuery;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewAssignmentSnapshot;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ReviewHistoryContentSource {
    private final ResultHistoryQuery results;
    private final HistoryCopies copies;
    private final HistoryCustodyQuery custody;

    /**
     * A result's own copy record is complete, so it names the people of every result that it copied. A source job is
     * kept beside it while its receipt vouches: the receipt also names the people whom that job read after the result,
     * and the next result then keeps their names after the receipt expires. Other source jobs are left out, because an
     * erasure can remove the receipt of a job whose result it keeps.
     */
    public List<ResultHistoryEntry> previousResults(ReviewAssignmentSnapshot assignment) {
        long workspaceId = assignment.item().workspaceId();
        var previous = results.forAssignment(workspaceId, assignment.id(), 20);
        var receipts = custody.findEach(
                workspaceId,
                previous.stream()
                        .flatMap(entry -> entry.sourceJobIds().stream())
                        .distinct()
                        .toList());
        return previous.stream()
                .filter(entry -> copies.record(new HistoryCopy(
                        entry.copyAuthorityComplete(),
                        entry.copiedIdentities(),
                        entry.repositoryIds(),
                        entry.sourceJobIds().stream()
                                .filter(job -> {
                                    var receipt = receipts.get(job);
                                    return receipt != null && receipt.complete();
                                })
                                .toList())))
                .toList();
    }
}
