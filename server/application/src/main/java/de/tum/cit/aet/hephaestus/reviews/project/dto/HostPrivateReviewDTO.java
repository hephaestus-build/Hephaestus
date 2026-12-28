package de.tum.cit.aet.hephaestus.reviews.project.dto;

import de.tum.cit.aet.hephaestus.platform.web.MentoringCopy;
import de.tum.cit.aet.hephaestus.reviews.project.dto.HostReviewDTO.HostReviewProblemDTO;
import de.tum.cit.aet.hephaestus.reviews.project.dto.HostReviewDTO.Outcome;
import de.tum.cit.aet.hephaestus.reviews.project.dto.HostReviewDTO.Severity;
import de.tum.cit.aet.hephaestus.reviews.reviewoutput.PrivateReviewReads.PrivateObservation;
import de.tum.cit.aet.hephaestus.reviews.reviewoutput.PrivateReviewReads.PrivateReview;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/** A private review as an editor host shows it to the member who asked for it. */
public record HostPrivateReviewDTO(
        @NonNull UUID reviewId,

        @Schema(
                description = "When the member sent the board. A host says that the review read the board as the member"
                        + " captured it then, and never names a version of the editor's file. Absent once the captured"
                        + " board is gone.")
        @Nullable
        Instant capturedAt,

        @NonNull String statusText,

        @Schema(
                requiredMode = RequiredMode.REQUIRED,
                description = "True once the review has closed. A closed review does not reopen, so a host stops"
                        + " reading it again.")
        boolean closed,

        @NonNull String audienceText,

        @Schema(
                requiredMode = RequiredMode.REQUIRED,
                description = "False once the captured board is gone: the review shows no observation.")
        boolean evidenceAvailable,

        @Schema(
                description = "What a host shows in place of the observations: why the review has none now. It never"
                        + " says that the work was checked and nothing was found. Absent when it shows observations.")
        @Nullable
        String observationsText,

        @NonNull List<HostPrivateObservationDTO> observations) {

    public static HostPrivateReviewDTO from(PrivateReview review) {
        boolean available = review.capturedAt() != null;
        var status = review.status().name();
        return new HostPrivateReviewDTO(
                review.reviewId(),
                review.capturedAt(),
                HostReviewDTO.text("status", status),
                review.status().isTerminal(),
                MentoringCopy.text("host.private-review.audience"),
                available,
                !available
                        ? MentoringCopy.text("host.private-review.evidence-unavailable")
                        : review.observations().isEmpty() ? HostReviewDTO.text("no-observations", status) : null,
                review.observations().stream()
                        .map(HostPrivateObservationDTO::from)
                        .toList());
    }

    /** The summary is absent where its sources may not be used for feedback, and so are its citations. */
    public record HostPrivateObservationDTO(
            @NonNull UUID observationId,
            @NonNull String practiceName,
            @NonNull Outcome outcome,
            @NonNull String outcomeText,
            @Nullable String summary,
            @NonNull Instant recordedAt,
            @NonNull List<HostReviewProblemDTO> problems,
            @NonNull List<HostPrivateCitationDTO> citations,

            @Schema(
                    description = "What the review did not read, as a host shows it. Absent when Hephaestus knows of"
                            + " nothing that it left out, or when the summary is absent.")
            @Nullable
            String notReadText) {

        static HostPrivateObservationDTO from(PrivateObservation observation) {
            var result = observation.result();
            return new HostPrivateObservationDTO(
                    result.id(),
                    result.practiceName(),
                    HostReviewDTO.code(Outcome.class, result.outcome().name()),
                    HostReviewDTO.text("outcome", result.outcome().name()),
                    result.summary(),
                    result.recordedAt(),
                    result.problems().stream()
                            .map(problem -> new HostReviewProblemDTO(
                                    problem.id(),
                                    HostReviewDTO.code(
                                            Severity.class, problem.severity().name()),
                                    HostReviewDTO.text(
                                            "severity", problem.severity().name()),
                                    problem.summary()))
                            .toList(),
                    observation.citations().stream()
                            .map(citation -> new HostPrivateCitationDTO(citation.elementId(), citation.label()))
                            .toList(),
                    result.notRead());
        }
    }

    /** An element of the captured board that the observation cites. A host names it by {@code label}. */
    public record HostPrivateCitationDTO(
            @NonNull String elementId,

            @Schema(description = "The element as the captured board named it.") @Nullable
            String label) {}
}
