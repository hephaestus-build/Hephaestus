package de.tum.cit.aet.hephaestus.mentoring.feedback.adapter;

import de.tum.cit.aet.hephaestus.mentoring.feedback.FeedbackBasisRead;
import de.tum.cit.aet.hephaestus.mentoring.feedback.FeedbackQueryRepository;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.WorkReadAccess;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAnswers;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ReviewAnswersQuery implements ReviewAnswers {
    private final FeedbackQueryRepository queries;
    private final FeedbackBasisRead basis;
    private final WorkReadAccess work;

    @Override
    public List<Link> matching(long workspaceId, long accountId, Collection<UUID> resultIds, String signal, int limit) {
        var visible = new ArrayList<Link>();
        for (var page = PageRequest.of(0, 256); ; page = page.next()) {
            var links = queries.matchingAnswers(workspaceId, resultIds, signal, page);
            if (links.isEmpty()) break;
            // A filter reveals the answer too. Check the whole piece, including work outside the filter.
            var snapshots = basis.readAll(
                    workspaceId,
                    links.stream().map(Link::getFeedbackId).distinct().toList());
            var byFeedback = new HashMap<UUID, Set<WorkReadAccess.Reviewed>>();
            var items = new HashSet<WorkReadAccess.Reviewed>();
            for (var link : links) {
                var support = snapshots.get(link.getFeedbackId());
                if (support == null || !support.readable()) continue;
                var required = new HashSet<WorkReadAccess.Reviewed>();
                support.results()
                        .forEach(result ->
                                required.add(new WorkReadAccess.Reviewed(result.reviewId(), result.itemId())));
                var item = link.getItemId();
                if (item != null && required.stream().noneMatch(entry -> entry.itemId() == item.longValue()))
                    required.add(new WorkReadAccess.Reviewed(null, item));
                byFeedback.put(link.getFeedbackId(), required);
                items.addAll(required);
            }
            var readable = work.readable(workspaceId, items, accountId);
            for (var link : links) {
                var required = byFeedback.get(link.getFeedbackId());
                if (required != null && readable.containsAll(required)) {
                    visible.add(link);
                    if (visible.size() >= limit) return visible;
                }
            }
            if (links.size() < page.getPageSize()) break;
        }
        return visible;
    }
}
