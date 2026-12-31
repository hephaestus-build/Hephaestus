package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.reviews.spi.Currentness;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewCaptureDecision;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.spi.CapturedApplicability;
import de.tum.cit.aet.hephaestus.work.spi.ItemSnapshot;
import java.time.Clock;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Names the sources that a review's practice versions read, those that their applicability conditions read, and the
 * source fingerprints that the review queues for the practices it measures. It compares the sources that the locked
 * plan queues with those of the unlocked read, which ran before the workspace lock.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ReviewSourceReads {
    private final JsonMapper json;
    private final List<CapturedApplicability> applicability;
    private final ProductItemQuery items;
    private final Clock clock;

    /**
     * What an item review reads before it takes the workspace lock: the currentness of the item's newest results that an
     * event review compares, the sources that every practice the gate selects reads, and their fingerprints. A practice
     * that the item's results or its readiness leave out still counts, because the locked step can queue it.
     *
     * @param readAt when the read of the fingerprints began, or null for a review that reads none
     */
    record UnlockedRead(
            Map<UUID, Currentness> currentness,
            Set<SourceKind> kinds,
            Map<SourceKind, String> fingerprints,
            @Nullable Instant readAt) {
        /** A review that pins its sources itself and compares none of them. */
        static UnlockedRead withoutFingerprints(Set<SourceKind> kinds) {
            return new UnlockedRead(Map.of(), kinds, Map.of(), null);
        }
    }

    /** Reads the fingerprints of {@code kinds}. It can fetch from the provider, so no transaction may be open. */
    UnlockedRead read(
            ItemSnapshot pinned, Set<SourceKind> kinds, @Nullable UUID occasion, Map<UUID, Currentness> currentness) {
        var submittedVersion = pinned.item().kind().isCapturedWork() ? pinned.version() : null;
        // Before the read, so that a change during the read is never older than the time that the result shows.
        var readAt = clock.instant();
        var fingerprints =
                items.read(pinned.item(), kinds, occasion, submittedVersion).fingerprints();
        return new UnlockedRead(currentness, kinds, fingerprints, readAt);
    }

    /**
     * The fingerprints of the sources that the locked plan queues, from the unlocked read. A practice that came to read
     * another source after the unlocked read refuses the request until it is asked again.
     */
    private static Map<SourceKind, String> fingerprints(Set<SourceKind> kinds, UnlockedRead unlocked) {
        if (!unlocked.kinds().containsAll(kinds))
            throw new ReviewRequestRejected(
                    ReviewRequestRejected.Reason.PRACTICES_CHANGED,
                    "The practices changed while the review was requested. Ask for the review again.");
        return unlocked.fingerprints();
    }

    /** The sources that these practice versions read, and those that their applicability conditions read. */
    Set<SourceKind> readKinds(ItemSnapshot item, List<JsonNode> definitions) {
        var kinds = new HashSet<SourceKind>();
        for (var raw : definitions) {
            var definition = json.treeToValue(raw, PracticeDefinition.class);
            definition.reads().sources().forEach(read -> kinds.add(read.source()));
            var conditions = definition.appliesWhen();
            if (conditions == null) continue;
            var clauses = conditions.anyOf().stream()
                    .map(condition -> new CapturedApplicability.Condition(
                            condition.changedPath(),
                            condition.diffContains(),
                            condition.hasItems(),
                            Boolean.TRUE.equals(condition.merged())))
                    .toList();
            for (var adapter : applicability)
                adapter.evaluate(item.item().kind(), clauses, List.of(), Map.of())
                        .forEach(clause -> kinds.add(clause.readFrom()));
        }
        return Set.copyOf(kinds);
    }

    /** The facts that a queued practice keeps: the fingerprints of its {@code kinds}, and when they were read. */
    JsonNode queuedSources(Set<SourceKind> kinds, UnlockedRead unlocked) {
        var facts = json.createObjectNode();
        var queued = facts.putObject(ReviewCaptureDecision.SOURCE_FINGERPRINTS);
        fingerprints(kinds, unlocked).forEach((kind, value) -> {
            if (kinds.contains(kind)) queued.put(kind.value(), value);
        });
        var readAt = unlocked.readAt();
        if (readAt != null && !queued.isEmpty()) facts.put(ReviewCaptureDecision.DECIDED_AT, readAt.toString());
        return facts;
    }
}
