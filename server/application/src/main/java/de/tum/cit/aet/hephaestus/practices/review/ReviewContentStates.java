package de.tum.cit.aet.hephaestus.practices.review;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.integration.core.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.integration.core.api.ItemRefDTO;
import de.tum.cit.aet.hephaestus.integration.core.spi.SubmittedVersions;
import de.tum.cit.aet.hephaestus.practices.review.dto.ReviewContentState;
import de.tum.cit.aet.hephaestus.practices.review.model.Review;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewVersionKind;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * What a read shows of each review's content (ADR 0167 decision 3; REVIEWS-CONTRACT W1 and W5). A review of a submitted
 * version that no longer reads {@code AVAILABLE} is {@code UNAVAILABLE} on every route. On today's routes, a team
 * review is {@code HIDDEN} otherwise; the coverage by file admits it only through the audience guard. Unavailable
 * comes first: once the ended version's rows are deleted, a hidden row would show zero coverage.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ReviewContentStates {
    /** The label of reviewed work whose content a read does not show. */
    public static final String WITHHELD_LABEL = "Team work";

    private final ItemIndexService items;
    private final SubmittedVersions versions;

    /** The state of each review of {@code page} on today's routes, keyed by review id. */
    public Map<UUID, ReviewContentState> onTodaysRoutes(long workspaceId, Collection<Review> page) {
        var unavailable = unavailable(workspaceId, page);
        Map<UUID, ReviewContentState> states = new LinkedHashMap<>();
        for (var review : page)
            states.put(
                    review.getId(),
                    unavailable.contains(review.getId())
                            ? ReviewContentState.UNAVAILABLE
                            : TeamAudience.shown(review) ? ReviewContentState.SHOWN : ReviewContentState.HIDDEN);
        return states;
    }

    /**
     * The reviews of {@code page} whose submitted version no longer reads {@code AVAILABLE}: one read of their items and
     * one question to the port for the whole page, and none for a page without a review of a submitted version. A
     * review whose item or version cannot be named is unavailable too: the read never shows content on a doubt.
     */
    public Set<UUID> unavailable(long workspaceId, Collection<Review> page) {
        var submitted = page.stream()
                .filter(review -> review.getVersionKind() == ReviewVersionKind.SUBMITTED_VERSION)
                .toList();
        if (submitted.isEmpty()) return Set.of();
        var itemRows = items.findAll(
                workspaceId,
                submitted.stream().map(Review::getItemId).distinct().toList());
        Set<UUID> unavailable = new HashSet<>();
        Map<UUID, SubmittedVersions.Ref> refs = new LinkedHashMap<>();
        for (var review : submitted) {
            var item = itemRows.get(review.getItemId());
            var ref = item == null || !item.kind().isTeamWork()
                    ? null
                    : SubmittedVersions.Ref.of(item.sourceId(), review.getItemVersion());
            if (ref == null) unavailable.add(review.getId());
            else refs.put(review.getId(), ref);
        }
        if (refs.isEmpty()) return unavailable;
        var states = versions.states(workspaceId, List.copyOf(Set.copyOf(refs.values())));
        refs.forEach((review, ref) -> {
            if (states.get(ref) != SubmittedVersions.State.AVAILABLE) unavailable.add(review);
        });
        return unavailable;
    }

    /** The reviewed work as a read that does not show the review's content names it: its id and kind only. */
    public static ItemRefDTO withheld(ItemRefDTO item) {
        return new ItemRefDTO(
                item.id(),
                item.kind(),
                null,
                item.provider(),
                WITHHELD_LABEL,
                null,
                null,
                null,
                null,
                item.removedAt());
    }
}
