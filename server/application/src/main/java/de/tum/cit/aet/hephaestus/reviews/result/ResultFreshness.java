package de.tum.cit.aet.hephaestus.reviews.result;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.model.ResultFacts;
import de.tum.cit.aet.hephaestus.reviews.review.ProductItemQuery;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewPracticeRepository;
import de.tum.cit.aet.hephaestus.reviews.spi.Currentness;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultEndReason;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultValidity;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewCaptureDecision;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemVersion;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.JsonNode;

/** The captured content dependencies of a result, compared with the work that can be read now. */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@NamedInterface(name = "result", propagate = false)
public class ResultFreshness implements FreshnessRead {
    /** The read that {@link #asOneRead} opened on this thread, if any. */
    private static final ThreadLocal<@Nullable OneRead> ACTIVE_READ = new ThreadLocal<>();

    private final ReviewPracticeRepository practices;
    private final ProductItemQuery items;

    /**
     * Runs {@code read} as one read of the workspace's sources: a later check of a piece of work takes the answer of an
     * earlier read of the same work that read every kind the check names. A read already open for the workspace on this thread is joined, and the answers
     * are dropped when the outermost read returns.
     */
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

    /** The delivery check needs the cause of an old result, including when its item is gone. */
    public Map<UUID, ResultValidity> sourceValidity(long workspaceId, Collection<Result> rows) {
        return freshnessFor(workspaceId, claims(rows)).entrySet().stream()
                .collect(Collectors.toUnmodifiableMap(
                        Map.Entry::getKey, entry -> entry.getValue().validity()));
    }

    public Map<UUID, Currentness> states(long workspaceId, Collection<Result> rows) {
        return currentness(freshnessFor(workspaceId, claims(rows)));
    }

    /**
     * The freshness of these results, with the reason that an unverifiable one cannot be checked and when each capture
     * read the work, for a caller that has already read their active items.
     */
    public Map<UUID, Freshness> freshness(
            long workspaceId, Collection<ResultFacts> rows, Map<Long, ItemRef> activeItems) {
        return freshnessFor(workspaceId, rows.stream().map(Claim::of).toList(), activeItems);
    }

    private static List<Claim> claims(Collection<Result> rows) {
        return rows.stream()
                .map(result -> new Claim(
                        result.getId(),
                        result.getWorkspaceId(),
                        result.getReviewId(),
                        result.getPracticeId(),
                        result.getItemId(),
                        result.getEndReason() == null
                                ? null
                                : result.getEndReason().name()))
                .toList();
    }

    /** Only these identity and lifecycle fields are needed when a query filters freshness before pagination. */
    public record Claim(
            UUID id,
            long workspaceId,
            UUID reviewId,
            long practiceId,
            long itemId,
            @Nullable String endReason) {
        static Claim of(ResultFacts result) {
            return new Claim(
                    result.id(),
                    result.workspaceId(),
                    result.reviewId(),
                    result.practiceId(),
                    result.itemId(),
                    result.endReason() == null ? null : result.endReason().name());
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
        if (rows.stream().anyMatch(result -> result.workspaceId() != workspaceId))
            throw new IllegalArgumentException("Results do not belong to the workspace");
        if (rows.isEmpty()) return Map.of();
        var captures = practices.sourceCaptures(
                workspaceId,
                rows.stream().map(Claim::reviewId).distinct().toArray(UUID[]::new),
                rows.stream().map(Claim::itemId).distinct().toArray(Long[]::new));
        var byCapture = captures.stream()
                .collect(Collectors.toMap(
                        capture -> new CaptureKey(capture.reviewId(), capture.practiceId(), capture.itemId()),
                        capture -> capture));
        var expected = new HashMap<UUID, Map<SourceKind, String>>();
        var capturedAt = new HashMap<UUID, Instant>();
        var workByResult = new HashMap<UUID, WorkRead>();
        var frozen = new HashSet<UUID>();
        for (var result : rows) {
            var producingCapture = Optional.ofNullable(
                    byCapture.get(new CaptureKey(result.reviewId(), result.practiceId(), result.itemId())));
            // A scan reads its frozen scope, never the repository's current default branch.
            if (producingCapture
                    .filter(value -> value.reviewKind() == ReviewKind.SCAN)
                    .isPresent()) frozen.add(result.id());
            workByResult.put(result.id(), WorkRead.of(result.itemId(), producingCapture.orElse(null)));
            var decision = producingCapture.stream()
                    .map(ResultSourceCapture::decision)
                    .filter(Objects::nonNull)
                    .findFirst();
            expected.put(
                    result.id(), decision.map(ResultFreshness::fingerprints).orElse(Map.of()));
            decision.map(ResultFreshness::decidedAt).ifPresent(at -> capturedAt.put(result.id(), at));
        }
        // Only a live result of work that still exists compares its sources. An ended result is stale, and a scan's
        // result is frozen. Read all the kinds that share an item, occasion and submitted version together. Each
        // kind's fingerprint is independent. If the combined read leaves a result's kind unanswered, read just that
        // result's kinds so a source failure affects only the results that compare it.
        var kindsByRead = new LinkedHashMap<WorkRead, Set<SourceKind>>();
        for (var result : rows)
            if (result.endReason() == null && refs.containsKey(result.itemId()) && !frozen.contains(result.id()))
                kindsByRead
                        .computeIfAbsent(Objects.requireNonNull(workByResult.get(result.id())), read -> new HashSet<>())
                        .addAll(Objects.requireNonNull(expected.get(result.id()))
                                .keySet());
        var currentByRead = new HashMap<WorkRead, Map<SourceKind, String>>();
        kindsByRead.forEach((read, kinds) -> currentByRead.put(read, currentFingerprints(refs, read, kinds)));
        var currentByScope = new HashMap<ReadScope, Map<SourceKind, String>>();
        var states = new HashMap<UUID, Freshness>();
        for (var result : rows) {
            var readAt = capturedAt.get(result.id());
            if (result.endReason() != null || !refs.containsKey(result.itemId())) {
                var reason = result.endReason() == null
                        ? ResultEndReason.REMOVED
                        : ResultEndReason.valueOf(result.endReason());
                states.put(result.id(), Freshness.ended(reason, readAt));
                continue;
            }
            if (frozen.contains(result.id())) {
                states.put(result.id(), Freshness.current(readAt));
                continue;
            }
            var compared = expected.getOrDefault(result.id(), Map.of());
            var read = Objects.requireNonNull(workByResult.get(result.id()));
            var answered = Objects.requireNonNull(currentByRead.get(read));
            // A result that compares every kind of the shared read would read the same kinds again.
            if (!answered.keySet().containsAll(compared.keySet())
                    && !compared.keySet().equals(kindsByRead.get(read)))
                answered = currentByScope.computeIfAbsent(
                        new ReadScope(read, compared.keySet()),
                        scope -> currentFingerprints(refs, read, scope.kinds()));
            states.put(result.id(), freshness(compared, answered, readAt));
        }
        return Map.copyOf(states);
    }

    /**
     * The work's current fingerprints of {@code kinds}, from one read. Inside {@link #asOneRead}, a check whose kinds a
     * kept read of the work answered takes that read's answer, so the read checks the work once. A check that names
     * another kind reads all of them again, kept and new, and that read is kept: every answer still comes from a single
     * read, so it never mixes what the work held at two moments. A read that fails is not kept. When it read more kinds
     * than the check names, the check reads its own kinds, so a failing source fails only the results that compare it.
     */
    private Map<SourceKind, String> currentFingerprints(Map<Long, ItemRef> refs, WorkRead read, Set<SourceKind> kinds) {
        if (kinds.isEmpty()) return Map.of();
        var item = Objects.requireNonNull(refs.get(read.itemId()));
        var open = ACTIVE_READ.get();
        if (open == null || open.workspaceId() != item.workspaceId())
            return items.read(item, Set.copyOf(kinds), read.occasion(), read.submittedVersion())
                    .fingerprints();
        var kept = open.reads().get(read);
        if (kept != null && kept.kinds().containsAll(kinds)) return kept.fingerprints();
        var wanted = new HashSet<>(kinds);
        if (kept != null) wanted.addAll(kept.kinds());
        var answer = items.read(item, Set.copyOf(wanted), read.occasion(), read.submittedVersion());
        if (answer.unreadReason() != null)
            return kept == null
                    ? Map.of()
                    : items.read(item, Set.copyOf(kinds), read.occasion(), read.submittedVersion())
                            .fingerprints();
        open.reads().put(read, new KeptRead(Set.copyOf(wanted), answer.fingerprints()));
        return answer.fingerprints();
    }

    /**
     * Brings this server's copy of what a freshness read of these results reads up to date with the provider, so that a
     * read after it does not answer from a mirror that another server filled or that this one evicted. It may
     * call the provider, so it runs with no transaction. A scan reads its frozen scope and needs nothing.
     */
    public void sync(long workspaceId, Collection<Result> rows) {
        requireNoTransaction();
        var owned = rows.stream()
                .filter(result -> result.getWorkspaceId() == workspaceId)
                .toList();
        if (owned.isEmpty()) return;
        var byCapture = practices
                .sourceCaptures(
                        workspaceId,
                        owned.stream().map(Result::getReviewId).distinct().toArray(UUID[]::new),
                        owned.stream().map(Result::getItemId).distinct().toArray(Long[]::new))
                .stream()
                .filter(capture -> capture.reviewKind() != ReviewKind.SCAN)
                .collect(Collectors.toMap(
                        capture -> new CaptureKey(capture.reviewId(), capture.practiceId(), capture.itemId()),
                        capture -> capture));
        var scopes = new HashSet<ReadScope>();
        for (var result : owned) {
            var capture =
                    byCapture.get(new CaptureKey(result.getReviewId(), result.getPracticeId(), result.getItemId()));
            if (capture == null) continue;
            var kinds = fingerprints(capture.decision()).keySet();
            if (!kinds.isEmpty()) scopes.add(new ReadScope(WorkRead.of(result.getItemId(), capture), kinds));
        }
        if (scopes.isEmpty()) return;
        var refs = items.findAll(
                workspaceId,
                scopes.stream().map(scope -> scope.work().itemId()).distinct().toList());
        for (var scope : scopes) {
            var item = refs.get(scope.work().itemId());
            if (item != null) items.sync(item, scope.kinds(), scope.work().occasion());
        }
    }

    /** {@link #sync(long, Collection)} for the sources that one capture fingerprinted, before {@link #check}. */
    public void sync(long workspaceId, long itemId, @Nullable UUID occasion, @Nullable JsonNode facts) {
        requireNoTransaction();
        var kinds = fingerprints(facts).keySet();
        if (kinds.isEmpty()) return;
        items.find(workspaceId, itemId).ifPresent(item -> items.sync(item, kinds, occasion));
    }

    /** A sync may call the provider, which a transaction must not wait on; a suspended one still holds its locks. */
    private static void requireNoTransaction() {
        if (TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("A source sync runs only outside a database transaction");
    }

    private record CaptureKey(UUID reviewId, long practiceId, long itemId) {}

    /** A read of {@code kinds} of a piece of work that ran, and what it answered. */
    private record KeptRead(Set<SourceKind> kinds, Map<SourceKind, String> fingerprints) {}

    private record OneRead(long workspaceId, Map<WorkRead, KeptRead> reads) {}

    private record ReadScope(WorkRead work, Set<SourceKind> kinds) {}

    /** One read of a piece of work, under its occasion or of its submitted version. */
    private record WorkRead(
            long itemId, @Nullable UUID occasion, @Nullable ItemVersion submittedVersion) {
        static WorkRead of(long itemId, @Nullable ResultSourceCapture capture) {
            if (capture == null) return new WorkRead(itemId, null, null);
            var version = capture.submittedVersion();
            return new WorkRead(itemId, capture.occasion(), version == null ? null : new ItemVersion(version, null));
        }
    }

    /** A requested review can reuse only the same readable footprint that its own capture recorded. */
    public boolean sameCapture(long workspaceId, Result result, UUID requestedReviewId) {
        if (result.getWorkspaceId() != workspaceId)
            throw new IllegalArgumentException("The result does not belong to the workspace");
        var captured = practices.sourceCaptures(
                workspaceId, new UUID[] {result.getReviewId(), requestedReviewId}, new Long[] {result.getItemId()});
        var maps = new HashMap<UUID, Map<SourceKind, String>>();
        captured.stream()
                .filter(row -> row.practiceId() == result.getPracticeId())
                .forEach(row -> maps.put(row.reviewId(), fingerprints(row.decision())));
        var previous = maps.getOrDefault(result.getReviewId(), Map.of());
        return !previous.isEmpty() && previous.equals(maps.get(requestedReviewId));
    }

    /**
     * Whether the sources that a capture fingerprinted still hold what it read, and which of them do not. The current
     * sources are read under the capture's occasion or from its submitted version when it pinned one.
     *
     * @param changed the sources whose current fingerprint differs from the captured one
     * @param unread the captured sources that cannot be fingerprinted now
     * @param unreadReason why the check is unverifiable: {@code RECORD_MISSING} for a capture that recorded no
     *     fingerprint, the code of the read that failed, or {@code SOURCE_UNREAD} for sources that read nothing now;
     *     null otherwise
     */
    public record Check(
            Currentness currentness,
            Set<String> changed,
            Set<String> unread,
            @Nullable String unreadReason) {}

    public Check check(
            long workspaceId,
            long itemId,
            @Nullable UUID occasion,
            @Nullable ItemVersion submittedVersion,
            @Nullable JsonNode facts) {
        var captured = fingerprints(facts);
        var item = items.find(workspaceId, itemId);
        if (item.isEmpty()) return new Check(Currentness.STALE, Set.of(), Set.of(), null);
        if (captured.isEmpty()) return new Check(Currentness.UNVERIFIABLE, Set.of(), Set.of(), "RECORD_MISSING");
        var read = items.read(item.orElseThrow(), captured.keySet(), occasion, submittedVersion);
        var current = read.fingerprints();
        var changed = new TreeSet<String>();
        var unread = new TreeSet<String>();
        captured.forEach((kind, fingerprint) -> {
            String now = current.get(kind);
            if (now == null) unread.add(kind.value());
            else if (!now.equals(fingerprint)) changed.add(kind.value());
        });
        var currentness = compare(captured, current);
        String unreadReason = currentness != Currentness.UNVERIFIABLE
                ? null
                : Objects.requireNonNullElse(read.unreadReason(), "SOURCE_UNREAD");
        return new Check(currentness, Set.copyOf(changed), Set.copyOf(unread), unreadReason);
    }

    private static Map<SourceKind, String> fingerprints(@Nullable JsonNode facts) {
        if (facts == null) return Map.of();
        var node = facts.path(ReviewCaptureDecision.SOURCE_FINGERPRINTS);
        if (!node.isObject() || node.isEmpty()) return Map.of();
        var result = new HashMap<SourceKind, String>();
        for (var entry : node.properties()) {
            var value = entry.getValue();
            if (!value.isString() || !value.asString().matches("[0-9a-f]{64}")) return Map.of();
            try {
                result.put(new SourceKind(entry.getKey()), value.asString());
            } catch (IllegalArgumentException invalidKind) {
                return Map.of();
            }
        }
        return Map.copyOf(result);
    }

    /**
     * {@link #compare} with what is known about an unverifiable answer: a missing record can never be verified, while
     * a source that cannot be read now can be read later.
     */
    static Freshness freshness(
            Map<SourceKind, String> captured, Map<SourceKind, String> current, @Nullable Instant capturedAt) {
        if (captured.isEmpty()) return Freshness.recordMissing();
        return Freshness.compared(compare(captured, current), capturedAt);
    }

    /** When the capture read its sources, as its readiness decision recorded it. */
    private static @Nullable Instant decidedAt(JsonNode decision) {
        var value = decision.path("decidedAt");
        if (!value.isString()) return null;
        try {
            return Instant.parse(value.asString());
        } catch (DateTimeParseException malformed) {
            return null;
        }
    }

    public static Currentness compare(Map<SourceKind, String> captured, Map<SourceKind, String> current) {
        if (captured.isEmpty()) return Currentness.UNVERIFIABLE;
        if (captured.entrySet().stream()
                .anyMatch(entry ->
                        current.containsKey(entry.getKey()) && !entry.getValue().equals(current.get(entry.getKey()))))
            return Currentness.STALE;
        return current.keySet().containsAll(captured.keySet()) ? Currentness.CURRENT : Currentness.UNVERIFIABLE;
    }
}
