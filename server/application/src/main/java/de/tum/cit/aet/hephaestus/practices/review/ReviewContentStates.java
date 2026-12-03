package de.tum.cit.aet.hephaestus.practices.review;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.integration.core.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.integration.core.api.ItemRefDTO;
import de.tum.cit.aet.hephaestus.integration.core.spi.SubmittedVersions;
import de.tum.cit.aet.hephaestus.practices.review.dto.ReviewContentState;
import de.tum.cit.aet.hephaestus.practices.review.model.Review;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewVersionKind;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * What a read shows of each review's content (ADR 0167 decision 3; REVIEWS-CONTRACT W1 and W5). A review of a submitted
 * version that no longer reads {@code AVAILABLE} is {@code UNAVAILABLE} on every route. Otherwise a team review is
 * {@code SHOWN} to a reader whom the content audience guard lets read its team, such as the workspace's staff, and
 * {@code HIDDEN} to anyone else; the coverage by file asks the guard itself. Unavailable comes first: once the ended
 * version's rows are deleted, a hidden row would show zero coverage. The reader is the signed-in account of the
 * request; a read without one shows no team content.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ReviewContentStates {
    /** The label of reviewed work whose content a read does not show. */
    public static final String WITHHELD_LABEL = "Team work";

    private final ItemIndexService items;
    private final SubmittedVersions versions;
    private final TeamReaders readers;

    /**
     * The state of each review of {@code page} for the reader, keyed by review id. A page with a team review asks the
     * guard once for every team the reader may read.
     */
    public Map<UUID, ReviewContentState> forReader(long workspaceId, Collection<Review> page) {
        return forReader(workspaceId, page, null);
    }

    Map<UUID, ReviewContentState> forReader(long workspaceId, Collection<Review> page, @Nullable TeamContent content) {
        // Every review of the page is read again here, also one that the request's team content already checked: the
        // counts were read in between, and a version that ended then, and whose rows the job deleted, must not read as
        // shown with zero counts.
        var unavailable = unavailable(workspaceId, page);
        Set<UUID> teams =
                content == null && page.stream().anyMatch(review -> review.getAudience() == ReviewAudience.TEAM)
                        ? readers.readableTeams(workspaceId)
                        : Set.of();
        Map<UUID, ReviewContentState> states = new LinkedHashMap<>();
        for (var review : page)
            states.put(
                    review.getId(),
                    unavailable.contains(review.getId()) || (content != null && content.ended(review))
                            ? ReviewContentState.UNAVAILABLE
                            : (content == null ? TeamReaders.readable(review, teams) : content.admits(review))
                                    ? ReviewContentState.SHOWN
                                    : ReviewContentState.HIDDEN);
        return states;
    }

    /** Whether the reader reads {@code review}'s content: any review but a team's, and a team's through the guard. */
    public boolean shows(long workspaceId, Review review) {
        return review.getAudience() != ReviewAudience.TEAM
                || TeamReaders.readable(review, readers.readableTeams(workspaceId));
    }

    /**
     * The state of each review of {@code page} on the member routes of its team, keyed by review id. The reader may read
     * every review of the page, so none is {@code HIDDEN}: a review is {@code SHOWN} until its version ends.
     */
    public Map<UUID, ReviewContentState> onMemberRoutes(
            long workspaceId, Collection<Review> page, Map<UUID, SubmittedVersions.Ref> versions) {
        var unavailable = unavailable(workspaceId, submitted(page), versions);
        Map<UUID, ReviewContentState> states = new LinkedHashMap<>();
        for (var review : page)
            states.put(
                    review.getId(),
                    unavailable.contains(review.getId()) ? ReviewContentState.UNAVAILABLE : ReviewContentState.SHOWN);
        return states;
    }

    /**
     * The reviews of {@code page} whose submitted version no longer reads {@code AVAILABLE}: one read of their items and
     * one question to the port for the whole page, and none for a page without a review of a submitted version. A
     * review whose item or version cannot be named is unavailable too: the read never shows content on a doubt.
     */
    public Set<UUID> unavailable(long workspaceId, Collection<Review> page) {
        return unavailableOf(workspaceId, submitted(page));
    }

    /**
     * As {@link #unavailable(long, Collection)}, for reviews of submitted versions that a read loaded as their three
     * columns only: a read that checks many reviews hydrates none of them.
     */
    public Set<UUID> unavailableOf(long workspaceId, Collection<SubmittedReview> reviews) {
        return unavailable(workspaceId, reviews, refs(workspaceId, reviews));
    }

    /**
     * The submitted version that each review of {@code page} read, keyed by review id, in one read of their items. A
     * review of anything else, or whose item or version cannot be named, is absent.
     */
    public Map<UUID, SubmittedVersions.Ref> reviewedVersions(long workspaceId, Collection<Review> page) {
        return refs(workspaceId, submitted(page));
    }

    private Map<UUID, SubmittedVersions.Ref> refs(long workspaceId, Collection<SubmittedReview> submitted) {
        if (submitted.isEmpty()) return Map.of();
        var itemRows = items.findAll(
                workspaceId,
                submitted.stream().map(SubmittedReview::itemId).distinct().toList());
        Map<UUID, SubmittedVersions.Ref> refs = new LinkedHashMap<>();
        for (var review : submitted) {
            var item = itemRows.get(review.itemId());
            var ref = item == null || !item.kind().isTeamWork()
                    ? null
                    : SubmittedVersions.Ref.of(item.sourceId(), review.itemVersion());
            if (ref != null) refs.put(review.id(), ref);
        }
        return refs;
    }

    private Set<UUID> unavailable(
            long workspaceId, Collection<SubmittedReview> submitted, Map<UUID, SubmittedVersions.Ref> refs) {
        if (submitted.isEmpty()) return Set.of();
        Set<UUID> unavailable = new HashSet<>();
        for (var review : submitted) if (!refs.containsKey(review.id())) unavailable.add(review.id());
        if (refs.isEmpty()) return unavailable;
        var states = versions.states(workspaceId, List.copyOf(Set.copyOf(refs.values())));
        refs.forEach((review, ref) -> {
            if (states.get(ref) != SubmittedVersions.State.AVAILABLE) unavailable.add(review);
        });
        return unavailable;
    }

    private static List<SubmittedReview> submitted(Collection<Review> page) {
        return page.stream()
                .filter(review -> review.getVersionKind() == ReviewVersionKind.SUBMITTED_VERSION)
                .map(review -> new SubmittedReview(review.getId(), review.getItemId(), review.getItemVersion()))
                .toList();
    }

    /** A review of a submitted version, as the version check reads it: its id, its item and the version it read. */
    public record SubmittedReview(
            UUID id, long itemId, @Nullable String itemVersion) {}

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
