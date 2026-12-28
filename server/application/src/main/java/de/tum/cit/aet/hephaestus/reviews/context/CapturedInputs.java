package de.tum.cit.aet.hephaestus.reviews.context;

import de.tum.cit.aet.hephaestus.work.evidence.AutomatedReviewReadinessReport;
import de.tum.cit.aet.hephaestus.work.evidence.UnreadIssue;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/**
 * What a review's capture read or decided beside the files of its folder, kept with the copy so that a later attempt
 * reads and decides nothing again. No sandbox receives it as such: the inputs of each practice hold what they need.
 *
 * @param item the item's record; null when no practice was ready to run
 * @param contextPaths the paths that each practice of a scan may read beside its file, by practice id
 * @param startedAt when the attempt that captured the work started
 * @param readiness which practices the captured evidence supports, and which of them do not apply
 * @param unreadIssues the private access decisions for links in this copy, absent in older copies
 */
public record CapturedInputs(
        @Nullable JsonNode item,
        Map<Long, List<String>> contextPaths,
        Instant startedAt,
        AutomatedReviewReadinessReport readiness,
        @Nullable List<UnreadIssue> unreadIssues) {
    public CapturedInputs {
        contextPaths = Map.copyOf(contextPaths);
        if (unreadIssues != null) unreadIssues = List.copyOf(unreadIssues);
    }
}
