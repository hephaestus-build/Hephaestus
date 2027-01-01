package de.tum.cit.aet.hephaestus.reviews.check;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewPracticeRepository;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewCaptureDecision;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** What the capture of each check left out of the reviewed work and of the other sources that the check names. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class NotReadLines {
    private final ReviewPracticeRepository practices;
    private final EvidenceRepository evidence;

    /**
     * The line of each check whose capture left something out, by check id. A check that an earlier release captured
     * has no line, because its capture did not record what it left out.
     *
     * @param readable checks whose words the reader may read
     */
    public Map<UUID, String> of(long workspaceId, Collection<ReviewCheck> readable) {
        if (readable.isEmpty()) return Map.of();
        var decisions = practices
                .sourceCaptures(
                        workspaceId,
                        readable.stream()
                                .map(ReviewCheck::getReviewId)
                                .distinct()
                                .toArray(UUID[]::new),
                        readable.stream().map(ReviewCheck::getItemId).distinct().toArray(Long[]::new))
                .stream()
                .filter(capture -> ReviewCaptureDecision.leftSomethingOut(capture.decision()))
                .collect(Collectors.toMap(
                        capture -> new Capture(capture.reviewId(), capture.practiceId(), capture.itemId()),
                        capture -> Objects.requireNonNull(capture.decision())));
        var partial = readable.stream()
                .filter(check -> decisions.containsKey(Capture.of(check)))
                .toList();
        if (partial.isEmpty()) return Map.of();
        Map<UUID, Set<String>> sources = new HashMap<>();
        for (var check : partial) {
            var kinds = check.sourceKinds();
            sources.put(check.getId(), kinds == null ? new HashSet<>() : new HashSet<>(kinds));
        }
        // A quote names its source also after its text ended.
        var quotes = evidence.findByWorkspaceIdAndCheckIdInOrderByCheckIdAscOrdinalAsc(workspaceId, sources.keySet());
        for (var quote : quotes)
            Objects.requireNonNull(sources.get(quote.getCheckId())).add(quote.getSource());
        Map<UUID, String> lines = new HashMap<>();
        for (var check : partial) {
            var line = ReviewCaptureDecision.notRead(
                    decisions.get(Capture.of(check)), Objects.requireNonNull(sources.get(check.getId())));
            if (line != null) lines.put(check.getId(), line);
        }
        return lines;
    }

    private record Capture(UUID reviewId, long practiceId, long itemId) {
        static Capture of(ReviewCheck check) {
            return new Capture(check.getReviewId(), check.getPracticeId(), check.getItemId());
        }
    }
}
