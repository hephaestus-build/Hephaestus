package de.tum.cit.aet.hephaestus.mentor.feedback.adapter;

import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackBasisRead;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackQueryRepository;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.WorkReadAccess;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAnswers;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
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
            var items = new HashSet<Long>();
            for (var link : links) {
                var item = link.getItemId();
                if (item != null) items.add(item);
            }
            snapshots.values().forEach(snapshot -> items.addAll(snapshot.itemIds()));
            var readable = work.readable(workspaceId, items, accountId);
            for (var link : links) {
                var support = snapshots.get(link.getFeedbackId());
                var item = link.getItemId();
                if (support != null
                        && support.readable()
                        && (item == null || readable.contains(item))
                        && readable.containsAll(support.itemIds())) {
                    visible.add(link);
                    if (visible.size() >= limit) return visible;
                }
            }
            if (links.size() < page.getPageSize()) break;
        }
        return visible;
    }
}
