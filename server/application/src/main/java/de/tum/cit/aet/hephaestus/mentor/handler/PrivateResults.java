package de.tum.cit.aet.hephaestus.mentor.handler;

import de.tum.cit.aet.hephaestus.agentruns.runtime.ProvenanceDigest;
import de.tum.cit.aet.hephaestus.mentor.handler.composition.FeedbackPackage;
import de.tum.cit.aet.hephaestus.reviews.handler.AdmissionConflictException;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.spi.AdmittedResultSnapshot;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/** The results a person's private sessions and feedback packages may read. */
final class PrivateResults {
    private PrivateResults() {}

    static Map<String, List<AdmittedResultSnapshot>> groups(ReviewJob job, List<AdmittedResultSnapshot> rows) {
        if (rows.stream()
                        .map(row -> row.candidate().developerId())
                        .distinct()
                        .limit(2)
                        .count()
                < 2) return Map.of();
        var people = new LinkedHashMap<Long, List<AdmittedResultSnapshot>>();
        for (var row : rows) {
            var person = row.candidate().developerId();
            if (person != null)
                people.computeIfAbsent(person, ignored -> new ArrayList<>()).add(row);
        }
        var groups = new LinkedHashMap<String, List<AdmittedResultSnapshot>>();
        for (var own : people.values()) {
            var first = own.stream()
                    .map(AdmittedResultSnapshot::id)
                    .min(UUID::compareTo)
                    .orElseThrow();
            var key = ProvenanceDigest.sha256Hex((job.getRunId() + "/" + first).getBytes(StandardCharsets.UTF_8));
            groups.put(key, List.copyOf(own));
        }
        return groups;
    }

    /** Select before both reads. No private text check or support window may use another person's result. */
    static List<AdmittedResultSnapshot> forPackage(FeedbackPackage request, List<AdmittedResultSnapshot> rows) {
        var ids = Set.copyOf(request.basisResultIds());
        var people = rows.stream()
                .filter(row -> ids.contains(row.id()))
                .map(row -> row.candidate().developerId())
                .distinct()
                .toList();
        if (people.size() != 1 || people.getFirst() == null || request.publicComposition())
            throw new AdmissionConflictException();
        return rows.stream()
                .filter(row -> Objects.equals(row.candidate().developerId(), people.getFirst()))
                .toList();
    }
}
