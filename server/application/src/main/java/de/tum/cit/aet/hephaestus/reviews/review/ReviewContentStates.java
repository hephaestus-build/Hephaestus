package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewContentState;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewVersionKind;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.api.ItemRefDTO;
import de.tum.cit.aet.hephaestus.work.api.TeamItemAttribution;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.SubmittedVersions;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * Selects what a review read shows (ADR 0167 decision 3). A team review is {@code HIDDEN} to a reader outside the team,
 * and a private review to every reader of these pages.
 * For an admitted reader, the read checks whether the submitted version is unavailable or ended first.
 * It then checks source attribution. Both checks can give {@code UNAVAILABLE}.
 * If both checks pass, the content is {@code SHOWN}. Coverage by file checks the audience guard directly.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ReviewContentStates {
    /** The label of a team's reviewed work whose content a read does not show. */
    public static final String WITHHELD_LABEL = "Team work";

    /** The label of a member's captured work on every page that is not their own. */
    public static final String CAPTURED_LABEL = "Captured board";

    private final ItemIndexService items;
    private final SubmittedVersions versions;
    private final TeamReaders readers;
    private final TeamItemAttribution attribution;

    /**
     * The state of each review of {@code page} for the reader, keyed by review id. A page with a team review asks the
     * guard once for every team the reader may read.
     */
    public Map<UUID, ReviewContentState> forReader(long workspaceId, Collection<Review> page) {
        return forReader(workspaceId, page, null);
    }

    Map<UUID, ReviewContentState> forReader(long workspaceId, Collection<Review> page, @Nullable TeamContent content) {
        Set<UUID> teams =
                content == null && page.stream().anyMatch(review -> review.getAudience() == ReviewAudience.TEAM)
                        ? readers.readableTeams(workspaceId)
                        : Set.of();
        Predicate<Review> admits = content == null ? review -> TeamReaders.readable(review, teams) : content::admits;
        // Recheck the admitted reviews after reading the counts. A version that ended in between can lose its rows.
        var admitted = page.stream().filter(admits).toList();
        var submitted = submitted(admitted);
        var refs = refs(workspaceId, submitted);
        var unavailable = new HashSet<>(unavailable(workspaceId, submitted, refs));
        if (content != null) {
            for (var review : admitted) {
                if (content.ended(review)) unavailable.add(review.getId());
            }
        }
        var withheld = withheldByAttribution(workspaceId, refs, unavailable);
        Map<UUID, ReviewContentState> states = new LinkedHashMap<>();
        for (var review : page) {
            var id = review.getId();
            ReviewContentState state;
            if (!admits.test(review)) {
                state = ReviewContentState.HIDDEN;
            } else if (unavailable.contains(id) || withheld.contains(id)) {
                state = ReviewContentState.UNAVAILABLE;
            } else {
                state = ReviewContentState.SHOWN;
            }
            states.put(id, state);
        }
        return states;
    }

    /**
     * Whether the reader reads {@code review}'s content on a shared page: a team's review through the guard, a private
     * review never, and any other review.
     */
    public boolean shows(long workspaceId, Review review) {
        return TeamAudience.shown(review) || TeamReaders.readable(review, readers.readableTeams(workspaceId));
    }

    /**
     * The state of each review on its team's member routes, keyed by review id. The reader may read every review of
     * the page. A review is {@code SHOWN} while its version is available and the item's source is readable.
     */
    public Map<UUID, ReviewContentState> onMemberRoutes(
            long workspaceId, Collection<Review> page, Map<UUID, SubmittedVersions.Ref> versions) {
        var unavailable = unavailable(workspaceId, submitted(page), versions);
        var withheldByAttribution = withheldByAttribution(workspaceId, versions, unavailable);
        Map<UUID, ReviewContentState> states = new LinkedHashMap<>();
        for (var review : page) {
            var id = review.getId();
            boolean withheld = unavailable.contains(id) || withheldByAttribution.contains(id);
            states.put(id, withheld ? ReviewContentState.UNAVAILABLE : ReviewContentState.SHOWN);
        }
        return states;
    }

    private Set<UUID> withheldByAttribution(
            long workspaceId, Map<UUID, SubmittedVersions.Ref> refs, Set<UUID> unavailable) {
        var attributionRead = attribution.check(
                workspaceId,
                refs.entrySet().stream()
                        .filter(version -> !unavailable.contains(version.getKey()))
                        .map(version -> version.getValue().teamItemId())
                        .distinct()
                        .toList());
        Set<UUID> withheld = new HashSet<>();
        refs.forEach((id, ref) -> {
            if (!unavailable.contains(id) && !attributionRead.allows(workspaceId, ref.teamItemId())) withheld.add(id);
        });
        return withheld;
    }

    /**
     * The reviews of {@code page} whose content no reader may see: the submitted version no longer reads
     * {@code AVAILABLE}, or a restriction withholds the work's source. The review reads and {@link TeamContent} ask this
     * one question, so they withhold the same reviews. One read of their items, one question to the port and one
     * attribution check for the whole page, and none for a page without a review of a submitted version. A review whose
     * item or version cannot be named is unavailable too: the read never shows content on a doubt.
     */
    public Set<UUID> unavailable(long workspaceId, Collection<Review> page) {
        return unavailableOf(workspaceId, submitted(page));
    }

    /**
     * As {@link #unavailable(long, Collection)}, for reviews of submitted versions that a read loaded as their three
     * columns only: a read that checks many reviews hydrates none of them.
     */
    public Set<UUID> unavailableOf(long workspaceId, Collection<SubmittedReview> reviews) {
        var refs = refs(workspaceId, reviews);
        var ended = unavailable(workspaceId, reviews, refs);
        var withheld = withheldByAttribution(workspaceId, refs, ended);
        if (withheld.isEmpty()) return ended;
        var unavailable = new HashSet<>(ended);
        unavailable.addAll(withheld);
        return unavailable;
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
            var ref = item == null || !item.kind().isSubmittedWork()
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

    /**
     * The reviewed work as a read that does not show the review's content names it: its id and kind, and when it was
     * removed. A {@code HIDDEN} read gets the UTC day of the removal.
     */
    public static ItemRefDTO withheld(ItemRefDTO item, boolean hidden) {
        return new ItemRefDTO(
                item.id(),
                item.kind(),
                null,
                item.provider(),
                new ItemKind(item.kind()).isCapturedWork() ? CAPTURED_LABEL : WITHHELD_LABEL,
                null,
                null,
                null,
                null,
                hidden ? dayOrNull(item.removedAt()) : item.removedAt());
    }

    /**
     * The UTC day of a time that a {@code HIDDEN} read carries (ADR 0125 decision 14: exact timings are coarsened).
     * {@link TeamAudience#REVIEW_LISTED_AT} sorts and filters a hidden review by the same value.
     */
    public static Instant day(Instant at) {
        return at.truncatedTo(ChronoUnit.DAYS);
    }

    /** As {@link #day}, for a time that may be absent. */
    public static @Nullable Instant dayOrNull(@Nullable Instant at) {
        return at == null ? null : day(at);
    }
}
