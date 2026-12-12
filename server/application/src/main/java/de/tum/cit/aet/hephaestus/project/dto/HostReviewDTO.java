package de.tum.cit.aet.hephaestus.project.dto;

import de.tum.cit.aet.hephaestus.core.web.MentoringCopy;
import de.tum.cit.aet.hephaestus.integration.core.spi.SubmittedSnapshots.ElementRef;
import de.tum.cit.aet.hephaestus.integration.core.spi.TeamReviewObservations;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/**
 * A team review as an editor host shows it. The server writes every text, so a host shows each as it is and interprets
 * no status, outcome or severity name.
 */
public record HostReviewDTO(
        @NonNull UUID reviewId,

        @Schema(requiredMode = RequiredMode.REQUIRED, description = "The team item of the reviewed version")
        long itemId,

        @NonNull UUID versionId,

        @Schema(requiredMode = RequiredMode.REQUIRED, description = "The number of the reviewed version in its item")
        int sequence,

        @NonNull String statusText,
        @NonNull String audienceText,

        @Schema(
                requiredMode = RequiredMode.REQUIRED,
                description = "False once the reviewed version has ended: the review shows no observation.")
        boolean evidenceAvailable,

        @Schema(
                description = "What a host shows in place of the observations once the reviewed version has ended;"
                        + " absent while the evidence is available.")
        @Nullable
        String evidenceText,

        @NonNull List<HostReviewObservationDTO> observations) {

    /** @param labels the index label of each cited element, as the reviewed version stored it */
    public static HostReviewDTO from(TeamReviewObservations.Page page, Map<ElementRef, String> labels) {
        return new HostReviewDTO(
                page.reviewId(),
                page.itemId(),
                page.versionId(),
                page.sequence(),
                text("status", page.status()),
                MentoringCopy.text("host.review.audience"),
                page.evidenceAvailable(),
                page.evidenceAvailable() ? null : MentoringCopy.text("host.review.evidence-unavailable"),
                page.observations().stream()
                        .map(observation -> HostReviewObservationDTO.from(observation, labels))
                        .toList());
    }

    /** The catalog text for one name of the status, outcome or severity sets of {@link TeamReviewObservations}. */
    public static String text(String group, String name) {
        return MentoringCopy.text(
                "host.review." + group + "." + name.toLowerCase(Locale.ROOT).replace('_', '-'));
    }

    /**
     * One observation. The summaries are absent where its sources may not be used for delivered feedback, and so are
     * its citations.
     */
    public record HostReviewObservationDTO(
            @NonNull UUID observationId,
            @NonNull String practiceName,
            @NonNull String outcomeText,
            @Nullable String summary,
            @NonNull Instant recordedAt,
            @NonNull List<HostReviewProblemDTO> problems,
            @NonNull List<HostObservationCitationDTO> citations) {

        static HostReviewObservationDTO from(
                TeamReviewObservations.Observation observation, Map<ElementRef, String> labels) {
            return new HostReviewObservationDTO(
                    observation.observationId(),
                    observation.practiceName(),
                    text("outcome", observation.outcome()),
                    observation.summary(),
                    observation.recordedAt(),
                    observation.problems().stream()
                            .map(problem -> new HostReviewProblemDTO(
                                    problem.problemId(), text("severity", problem.severity()), problem.summary()))
                            .toList(),
                    observation.anchors().stream()
                            .map(anchor -> {
                                @Nullable UUID snapshot = anchor.snapshotId();
                                return new HostObservationCitationDTO(
                                        anchor.versionId(),
                                        snapshot,
                                        anchor.elementId(),
                                        snapshot == null
                                                ? null
                                                : labels.get(new ElementRef(snapshot, anchor.elementId())));
                            })
                            .toList());
        }
    }

    public record HostReviewProblemDTO(
            @NonNull UUID problemId,
            @NonNull String severityText,
            @Nullable String summary) {}

    /**
     * An element of the reviewed version that the observation cites. A host names the element by {@code label}, never
     * by the node that the editor holds now, which may have changed or gone.
     */
    public record HostObservationCitationDTO(
            @NonNull UUID versionId,

            @Schema(description = "Absent once the version's snapshot is gone.") @Nullable
            UUID snapshotId,

            @NonNull String elementId,

            @Schema(
                    description = "The element as the reviewed version's index named it; absent when the version has"
                            + " ended or its index holds no such element.")
            @Nullable
            String label) {}
}
