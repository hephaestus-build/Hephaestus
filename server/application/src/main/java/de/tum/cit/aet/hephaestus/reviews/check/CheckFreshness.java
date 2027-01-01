package de.tum.cit.aet.hephaestus.reviews.check;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.model.CheckFacts;
import de.tum.cit.aet.hephaestus.reviews.review.ProductItemQuery;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewPracticeRepository;
import de.tum.cit.aet.hephaestus.reviews.spi.Currentness;
import de.tum.cit.aet.hephaestus.reviews.spi.NoLongerHolds;
import de.tum.cit.aet.hephaestus.reviews.spi.CheckValidity;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewCaptureDecision;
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

/** The captured content dependencies of a check, compared with the work that can be read now. */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@NamedInterface(name = "check", propagate = false)
public class CheckFreshness implements FreshnessRead {
    /** The read that {@link #asOneRead} opened on this thread, if any. */
    private static final ThreadLocal<@Nullable OneRead> ACTIVE_READ = new ThreadLocal<>();

    private final ReviewPracticeRepository practices;
    private final ProductItemQuery items;
    private final CheckRepository checks;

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
            return new Claim(
                    check.id(), check.workspaceId(), check.reviewId(), check.practiceId(), check.itemId());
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
        if (rows.stream().anyMatch(check -> check.workspaceId() != workspaceId))
            throw new IllegalArgumentException("Checks do not belong to the workspace");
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
        var workByCheck = new HashMap<UUID, WorkRead>();
        for (var check : rows) {
            var producingCapture = Optional.ofNullable(
                    byCapture.get(new CaptureKey(check.reviewId(), check.practiceId(), check.itemId())));
            workByCheck.put(check.id(), WorkRead.of(check.itemId(), producingCapture.orElse(null)));
            var decision = producingCapture.stream()
                    .map(CheckSourceCapture::decision)
                    .filter(Objects::nonNull)
                    .findFirst();
            expected.put(
                    check.id(), decision.map(CheckFreshness::fingerprints).orElse(Map.of()));
            decision.map(CheckFreshness::decidedAt).ifPresent(at -> capturedAt.put(check.id(), at));
        }
        var replaced = Set.copyOf(checks.findReplacedIds(
                workspaceId, rows.stream().map(Claim::id).distinct().toArray(UUID[]::new)));
        // Only the newest check of work that still exists compares its sources. A check that a newer one replaced
        // no longer holds, whatever its sources say. Read all the kinds that share an item, occasion and submitted
        // version together. Each
        // kind's fingerprint is independent. If the combined read leaves a check's kind unanswered, read just that
        // check's kinds so a source failure affects only the checks that compare it.
        var kindsByRead = new LinkedHashMap<WorkRead, Set<SourceKind>>();
        for (var check : rows)
            if (!replaced.contains(check.id()) && refs.containsKey(check.itemId()))
                kindsByRead
                        .computeIfAbsent(Objects.requireNonNull(workByCheck.get(check.id())), read -> new HashSet<>())
                        .addAll(Objects.requireNonNull(expected.get(check.id()))
                                .keySet());
        var currentByRead = new HashMap<WorkRead, Map<SourceKind, String>>();
        kindsByRead.forEach((read, kinds) -> currentByRead.put(read, currentFingerprints(refs, read, kinds)));
        var currentByScope = new HashMap<ReadScope, Map<SourceKind, String>>();
        var states = new HashMap<UUID, Freshness>();
        for (var check : rows) {
            var readAt = capturedAt.get(check.id());
            if (replaced.contains(check.id()) || !refs.containsKey(check.itemId())) {
                var reason = refs.containsKey(check.itemId()) ? NoLongerHolds.NEWER_CHECK : NoLongerHolds.WORK_GONE;
                states.put(check.id(), Freshness.lapsed(reason, readAt));
                continue;
            }
            var compared = expected.getOrDefault(check.id(), Map.of());
            var read = Objects.requireNonNull(workByCheck.get(check.id()));
            var answered = Objects.requireNonNull(currentByRead.get(read));
            // A check that compares every kind of the shared read would read the same kinds again.
            if (!answered.keySet().containsAll(compared.keySet())
                    && !compared.keySet().equals(kindsByRead.get(read)))
                answered = currentByScope.computeIfAbsent(
                        new ReadScope(read, compared.keySet()),
                        scope -> currentFingerprints(refs, read, scope.kinds()));
            states.put(check.id(), freshness(compared, answered, readAt));
        }
        return Map.copyOf(states);
    }

    /**
     * The work's current fingerprints of {@code kinds}, from one read. Inside {@link #asOneRead}, a check whose kinds a
     * kept read of the work answered takes that read's answer, so the read checks the work once. A check that names
     * another kind reads all of them again, kept and new, and that read is kept: every answer still comes from a single
     * read, so it never mixes what the work held at two moments. A read that fails is not kept. When it read more kinds
     * than the check names, the check reads its own kinds, so a failing source fails only the checks that compare it.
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
     * Brings this server's copy of what a freshness read of these checks reads up to date with the provider, so that a
     * read after it does not answer from a mirror that another server filled or that this one evicted. It may
     * call the provider, so it runs with no transaction.
     */
    public void sync(long workspaceId, Collection<ReviewCheck> rows) {
        requireNoTransaction();
        var owned = rows.stream()
                .filter(check -> check.getWorkspaceId() == workspaceId)
                .toList();
        if (owned.isEmpty()) return;
        var byCapture = practices
                .sourceCaptures(
                        workspaceId,
                        owned.stream().map(ReviewCheck::getReviewId).distinct().toArray(UUID[]::new),
                        owned.stream().map(ReviewCheck::getItemId).distinct().toArray(Long[]::new))
                .stream()
                .collect(Collectors.toMap(
                        capture -> new CaptureKey(capture.reviewId(), capture.practiceId(), capture.itemId()),
                        capture -> capture));
        var scopes = new HashSet<ReadScope>();
        for (var check : owned) {
            var capture =
                    byCapture.get(new CaptureKey(check.getReviewId(), check.getPracticeId(), check.getItemId()));
            if (capture == null) continue;
            var kinds = fingerprints(capture.decision()).keySet();
            if (!kinds.isEmpty()) scopes.add(new ReadScope(WorkRead.of(check.getItemId(), capture), kinds));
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
        static WorkRead of(long itemId, @Nullable CheckSourceCapture capture) {
            if (capture == null) return new WorkRead(itemId, null, null);
            var version = capture.submittedVersion();
            return new WorkRead(itemId, capture.occasion(), version == null ? null : new ItemVersion(version, null));
        }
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

    static Map<SourceKind, String> fingerprints(@Nullable JsonNode facts) {
        if (facts == null) return Map.of();
        var node = facts.path(ReviewCaptureDecision.SOURCE_FINGERPRINTS);
        if (!node.isObject() || node.isEmpty()) return Map.of();
        var check = new HashMap<SourceKind, String>();
        for (var entry : node.properties()) {
            var value = entry.getValue();
            if (!value.isString() || !value.asString().matches("[0-9a-f]{64}")) return Map.of();
            try {
                check.put(new SourceKind(entry.getKey()), value.asString());
            } catch (IllegalArgumentException invalidKind) {
                return Map.of();
            }
        }
        return Map.copyOf(check);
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

    /** When the review read the sources that a check is compared with. */
    static @Nullable Instant decidedAt(JsonNode decision) {
        var value = decision.path(ReviewCaptureDecision.DECIDED_AT);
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
