package de.tum.cit.aet.hephaestus.reviews.result;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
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

/** What the capture of each result left out of the reviewed work and of the other sources that the result names. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class NotReadLines {
    private final ReviewPracticeRepository practices;
    private final EvidenceRepository evidence;

    /**
     * The line of each result whose capture left something out, by result id. A result that an earlier release captured
     * has no line, because its capture did not record what it left out.
     *
     * @param readable results whose words the reader may read
     */
    public Map<UUID, String> of(long workspaceId, Collection<Result> readable) {
        if (readable.isEmpty()) return Map.of();
        var decisions = practices
                .sourceCaptures(
                        workspaceId,
                        readable.stream().map(Result::getReviewId).distinct().toArray(UUID[]::new),
                        readable.stream().map(Result::getItemId).distinct().toArray(Long[]::new))
                .stream()
                .filter(capture -> ReviewCaptureDecision.leftSomethingOut(capture.decision()))
                .collect(Collectors.toMap(
                        capture -> new Capture(capture.reviewId(), capture.practiceId(), capture.itemId()),
                        capture -> Objects.requireNonNull(capture.decision())));
        var partial = readable.stream()
                .filter(result -> decisions.containsKey(Capture.of(result)))
                .toList();
        if (partial.isEmpty()) return Map.of();
        Map<UUID, Set<String>> sources = new HashMap<>();
        for (var result : partial) {
            var kinds = result.sourceKinds();
            sources.put(result.getId(), kinds == null ? new HashSet<>() : new HashSet<>(kinds));
        }
        // A quote names its source also after its text ended.
        var quotes = evidence.findByWorkspaceIdAndResultIdInOrderByResultIdAscOrdinalAsc(workspaceId, sources.keySet());
        for (var quote : quotes)
            Objects.requireNonNull(sources.get(quote.getResultId())).add(quote.getSource());
        Map<UUID, String> lines = new HashMap<>();
        for (var result : partial) {
            var line = ReviewCaptureDecision.notRead(
                    decisions.get(Capture.of(result)), Objects.requireNonNull(sources.get(result.getId())));
            if (line != null) lines.put(result.getId(), line);
        }
        return lines;
    }

    private record Capture(UUID reviewId, long practiceId, long itemId) {
        static Capture of(Result result) {
            return new Capture(result.getReviewId(), result.getPracticeId(), result.getItemId());
        }
    }
}
