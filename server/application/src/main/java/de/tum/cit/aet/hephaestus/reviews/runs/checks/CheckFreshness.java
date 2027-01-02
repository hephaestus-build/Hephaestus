package de.tum.cit.aet.hephaestus.reviews.runs.checks;

import de.tum.cit.aet.hephaestus.context.entities.items.SourceKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.context.evidence.ReadVersions;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.Freshness;
import de.tum.cit.aet.hephaestus.reviews.checks.model.CheckFacts;
import de.tum.cit.aet.hephaestus.reviews.checks.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckValidity;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.NoLongerHolds;
import de.tum.cit.aet.hephaestus.reviews.review.ProductItemQuery;
import de.tum.cit.aet.hephaestus.reviews.review.spi.Currentness;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Service;

/** The captured content dependencies of a check, compared with the work that can be read now. */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@NamedInterface(name = "check", propagate = false)
public class CheckFreshness implements FreshnessRead {
    /** The read that {@link #asOneRead} opened on this thread, if any. */
    private static final ThreadLocal<@Nullable OneRead> ACTIVE_READ = new ThreadLocal<>();

    private final ProductItemQuery items;
    private final CheckRepository checks;
    private final ReadVersions versions;

    private record Root(long item, ItemVersion revision) {}

    private record OneRead(long workspaceId, Map<Root, Currentness> revisions) {}

    /** Share a revision lookup only within one read of the same workspace. */
    @Override
    public <T> T asOneRead(long workspaceId, Supplier<T> read) {
        var open = ACTIVE_READ.get();
        if (open != null && open.workspaceId() == workspaceId) return read.get();
        ACTIVE_READ.set(new OneRead(workspaceId, new HashMap<>()));
        try {
            return read.get();
        } finally {
            if (open == null) ACTIVE_READ.remove();
            else ACTIVE_READ.set(open);
        }
    }

    public ScopedValue.Carrier prepare(long workspaceId, Collection<UUID> ids) {
        var pins = ids.isEmpty() ? List.<CheckPin>of() : checks.pins(workspaceId, ids);
        var roots = new HashMap<Root, Currentness>();
        return versions.prepare(pins.stream()
                .filter(pin -> pin.revision() != null)
                .map(pin -> new ReadVersions.Check(
                        pin.access(workspaceId),
                        pin.checkId(),
                        pin.itemId(),
                        new ItemVersion(Objects.requireNonNull(pin.revision()), pin.baseVersion())))
                .filter(check -> roots.computeIfAbsent(
                                new Root(check.item(), check.revision()),
                                root -> items.find(workspaceId, root.item())
                                        .map(item -> items.compareRevision(item, root.revision()))
                                        .orElse(Currentness.STALE))
                        == Currentness.CURRENT)
                .toList());
    }

    /** The delivery check needs the cause of an old check, including when its item is gone. */
    public Map<UUID, CheckValidity> sourceValidity(long workspaceId, Collection<ReviewCheck> rows) {
        return freshnessFor(workspaceId, claims(rows)).entrySet().stream()
                .collect(Collectors.toUnmodifiableMap(
                        Map.Entry::getKey, entry -> entry.getValue().validity()));
    }

    public Map<UUID, Currentness> states(long workspaceId, Collection<ReviewCheck> rows) {
        return currentness(freshnessFor(workspaceId, claims(rows)));
    }

    /**
     * The freshness of these checks, with the reason that an unverifiable one cannot be checked and when each capture
     * read the work, for a caller that has already read their active items.
     */
    public Map<UUID, Freshness> freshness(
            long workspaceId, Collection<CheckFacts> rows, Map<Long, ItemRef> activeItems) {
        return freshnessFor(workspaceId, rows.stream().map(Claim::of).toList(), activeItems);
    }

    private static List<Claim> claims(Collection<ReviewCheck> rows) {
        return rows.stream()
                .map(check -> new Claim(
                        check.getId(),
                        check.getWorkspaceId(),
                        check.getReviewId(),
                        check.getPracticeId(),
                        check.getItemId()))
                .toList();
    }

    /** Only these identity fields are needed when a query filters freshness before pagination. */
    public record Claim(UUID id, long workspaceId, UUID reviewId, long practiceId, long itemId) {
        static Claim of(CheckFacts check) {
            return new Claim(check.id(), check.workspaceId(), check.reviewId(), check.practiceId(), check.itemId());
        }
    }

    @Override
    public Map<UUID, Currentness> currentness(long workspaceId, Collection<Claim> rows) {
        return currentness(freshnessFor(workspaceId, rows));
    }

    private static Map<UUID, Currentness> currentness(Map<UUID, Freshness> freshness) {
        return freshness.entrySet().stream()
                .collect(Collectors.toUnmodifiableMap(
                        Map.Entry::getKey, entry -> entry.getValue().currentness()));
    }

    private Map<UUID, Freshness> freshnessFor(long workspaceId, Collection<Claim> rows) {
        requireWorkspace(workspaceId, rows);
        return freshnessFor(
                workspaceId,
                rows,
                rows.isEmpty()
                        ? Map.of()
                        : items.findAll(
                                workspaceId,
                                rows.stream().map(Claim::itemId).distinct().toList()));
    }

    private Map<UUID, Freshness> freshnessFor(long workspaceId, Collection<Claim> rows, Map<Long, ItemRef> refs) {
        requireWorkspace(workspaceId, rows);
        if (rows.isEmpty()) return Map.of();
        var ids = rows.stream().map(Claim::id).distinct().toList();
        var pins = checks.pins(workspaceId, ids).stream().collect(Collectors.toMap(CheckPin::checkId, pin -> pin));
        var replaced = Set.copyOf(checks.findReplacedIds(workspaceId, ids.toArray(UUID[]::new)));
        var times = versions.times(workspaceId, ids);
        var results = new HashMap<UUID, Freshness>();
        var open = ACTIVE_READ.get();
        Map<Root, Currentness> revisions =
                open != null && open.workspaceId() == workspaceId ? open.revisions() : new HashMap<>();
        for (var claim : rows) {
            var item = refs.get(claim.itemId());
            var at = times.get(claim.id());
            var pin = pins.get(claim.id());
            Freshness result;
            if (replaced.contains(claim.id())) result = Freshness.lapsed(NoLongerHolds.NEWER_CHECK, at);
            else if (item == null) result = Freshness.lapsed(NoLongerHolds.WORK_GONE, at);
            else if (pin == null
                    || pin.revision() == null
                    || !pin.reviewId().equals(claim.reviewId())
                    || pin.itemId() != claim.itemId()) result = Freshness.recordMissing();
            else {
                var revision = new ItemVersion(pin.revision(), pin.baseVersion());
                var now = revisions.computeIfAbsent(
                        new Root(item.itemId(), revision), _ -> items.compareRevision(item, revision));
                result = now == Currentness.CURRENT
                        ? parts(workspaceId, pin, revision, at)
                        : Freshness.compared(now, at);
            }
            results.put(claim.id(), result);
        }
        return Map.copyOf(results);
    }

    private static void requireWorkspace(long workspaceId, Collection<Claim> rows) {
        if (rows.stream().anyMatch(check -> check.workspaceId() != workspaceId))
            throw new IllegalArgumentException("Checks do not belong to the workspace");
    }

    private Freshness parts(long workspaceId, CheckPin pin, ItemVersion revision, @Nullable Instant at) {
        return switch (versions.compare(pin.access(workspaceId), pin.checkId(), pin.itemId(), revision)) {
            case CHANGED -> Freshness.compared(Currentness.STALE, at);
            case UNAVAILABLE -> Freshness.compared(Currentness.UNVERIFIABLE, at);
            case WITHDRAWN -> Freshness.recordMissing();
            case SAME -> Freshness.current(at);
        };
    }

    /** A later check can supersede an earlier one without a change to the work itself. */
    public Currentness review(long workspaceId, UUID reviewId, long itemId, ItemVersion revision) {
        var item = items.find(workspaceId, itemId);
        if (item.isEmpty()) return Currentness.STALE;
        var state = items.compareRevision(item.orElseThrow(), revision);
        if (state != Currentness.CURRENT) return state;
        var ids = checks.findByWorkspaceIdAndReviewIdOrderByRecordedAtAscIdAsc(workspaceId, reviewId).stream()
                .map(ReviewCheck::getId)
                .toList();
        if (ids.isEmpty()) return state;
        var pins = checks.pins(workspaceId, ids);
        if (pins.size() != ids.size()) return Currentness.UNVERIFIABLE;
        for (var pin : pins) {
            var result = parts(workspaceId, pin, revision, null).currentness();
            if (result == Currentness.STALE) return result;
            if (result == Currentness.UNVERIFIABLE) state = result;
        }
        return state;
    }

    record Context(@Nullable Instant at, ReadVersions.@Nullable Evidence evidence) {
        Set<SourceKind> currentSources() {
            return evidence == null ? Set.of() : evidence.current();
        }
    }

    Set<SourceKind> confirm(ReadVersions.Evidence evidence, Set<SourceKind> sources) {
        return versions.confirm(evidence, sources);
    }

    Context context(long workspaceId, UUID check, ItemRef item) {
        var ids = List.of(check);
        var at = versions.times(workspaceId, ids).get(check);
        var pins = checks.pins(workspaceId, ids);
        if (pins.size() == 1) {
            var pin = pins.getFirst();
            if (pin.revision() != null && pin.itemId() == item.itemId()) {
                var version = new ItemVersion(pin.revision(), pin.baseVersion());
                if (items.compareRevision(item, version) == Currentness.CURRENT)
                    return new Context(
                            at,
                            versions.evidence(
                                    new ReadVersions.Check(pin.access(workspaceId), check, pin.itemId(), version)));
            }
        }
        return new Context(at, null);
    }
}
