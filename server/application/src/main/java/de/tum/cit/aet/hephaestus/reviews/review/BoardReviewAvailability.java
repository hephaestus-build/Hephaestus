package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewVersionKind;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.SourceSuppressions;
import de.tum.cit.aet.hephaestus.work.spi.SubmittedVersions;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Whether what a board review found may still be read: a board's version ends, and a person can restrict their data. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class BoardReviewAvailability {
    private final ItemIndexService items;
    private final SubmittedVersions versions;
    private final SourceSuppressions suppressions;

    /**
     * The reviews of {@code page} whose content no reader may see: the version ended, or a restriction withholds the
     * board. A review whose board or version cannot be named is one of them too: a read never shows content on a doubt.
     * It costs the same number of statements for every page, and none for a page without a board review.
     */
    public Set<UUID> unavailable(long workspaceId, Collection<Review> page) {
        var submitted = page.stream()
                .filter(review -> review.getVersionKind() == ReviewVersionKind.SUBMITTED_VERSION)
                .toList();
        if (submitted.isEmpty()) return Set.of();
        var refs = refs(workspaceId, submitted);
        var states = versions.states(workspaceId, Set.copyOf(refs.values()));
        var withheld = suppressions.suppressed(
                workspaceId,
                ItemKind.CAPTURED_BOARD,
                refs.values().stream().map(SubmittedVersions.Ref::boardId).collect(Collectors.toSet()));
        Set<UUID> unavailable = new HashSet<>();
        for (var review : submitted) {
            var ref = refs.get(review.getId());
            if (ref == null || states.get(ref) != SubmittedVersions.State.AVAILABLE || withheld.contains(ref.boardId()))
                unavailable.add(review.getId());
        }
        return unavailable;
    }

    private Map<UUID, SubmittedVersions.Ref> refs(long workspaceId, List<Review> submitted) {
        var boards = items.findAll(
                workspaceId,
                submitted.stream().map(Review::getItemId).distinct().toList());
        Map<UUID, SubmittedVersions.Ref> refs = new HashMap<>();
        for (var review : submitted) {
            var item = boards.get(review.getItemId());
            var ref = item == null || !item.kind().isCapturedWork()
                    ? null
                    : SubmittedVersions.Ref.of(item.sourceId(), review.getItemVersion());
            if (ref != null) refs.put(review.getId(), ref);
        }
        return refs;
    }
}
