package de.tum.cit.aet.hephaestus.reviews.runs.host.dto;

import de.tum.cit.aet.hephaestus.platform.web.MentoringCopy;
import de.tum.cit.aet.hephaestus.platform.web.OpenWireCode;
import de.tum.cit.aet.hephaestus.reviews.runs.reviewoutput.BoardReviewReads.BoardCheck;
import de.tum.cit.aet.hephaestus.reviews.runs.reviewoutput.BoardReviewReads.Detail;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/**
 * A review of a board as an editor host shows it to a member who opened that board. A host can use the outcome and
 * severity codes to style the server's text. It shows the text even when it does not recognize a code.
 */
public record HostBoardReviewDTO(
        @NonNull HostBoardReviewSummaryDTO review,

        @Schema(
                description = "What a host shows in place of the checks: why the review has none now. It never"
                        + " says that the work was checked and nothing was found. Absent when it shows checks.")
        @Nullable
        String checksText,

        @NonNull List<HostBoardCheckDTO> checks) {

    public static HostBoardReviewDTO from(Detail detail) {
        return new HostBoardReviewDTO(
                HostBoardReviewSummaryDTO.from(detail.review()),
                detail.checks().isEmpty()
                        ? text("no-checks", detail.review().status().name())
                        : null,
                detail.checks().stream().map(HostBoardCheckDTO::from).toList());
    }

    @OpenWireCode
    @Schema(name = "HostCheckOutcome")
    public enum Outcome {
        MET,
        NOT_MET,
        DOES_NOT_APPLY,
        COULD_NOT_DETERMINE
    }

    @OpenWireCode
    @Schema(name = "HostProblemSeverity")
    public enum Severity {
        CRITICAL,
        MAJOR,
        MINOR,
        TRIVIAL
    }

    /** The catalog text for one name of the status, outcome or severity sets, or why a review shows no check. */
    public static String text(String group, String name) {
        return MentoringCopy.text(
                "host.review." + group + "." + name.toLowerCase(Locale.ROOT).replace('_', '-'));
    }

    /** The summary is absent where its sources may not be used for feedback, and so are its citations. */
    public record HostBoardCheckDTO(
            @NonNull UUID checkId,
            @NonNull String practiceName,
            @NonNull Outcome outcome,
            @NonNull String outcomeText,
            @Nullable String summary,
            @NonNull Instant recordedAt,
            @NonNull List<HostBoardProblemDTO> problems,
            @NonNull List<HostBoardCitationDTO> citations,

            @Schema(
                    description = "What the review did not read, as a host shows it. Absent when Hephaestus knows of"
                            + " nothing that it left out, or when the summary is absent.")
            @Nullable
            String notReadText) {

        static HostBoardCheckDTO from(BoardCheck found) {
            var check = found.check();
            var outcome = check.outcome().name();
            return new HostBoardCheckDTO(
                    check.id(),
                    check.practiceName(),
                    Outcome.valueOf(outcome),
                    text("outcome", outcome),
                    check.summary(),
                    check.recordedAt(),
                    check.problems().stream()
                            .map(problem -> new HostBoardProblemDTO(
                                    problem.id(),
                                    Severity.valueOf(problem.severity().name()),
                                    text("severity", problem.severity().name()),
                                    problem.summary()))
                            .toList(),
                    found.citations().stream()
                            .map(citation -> new HostBoardCitationDTO(citation.elementId(), citation.label()))
                            .toList(),
                    check.notRead());
        }
    }

    public record HostBoardProblemDTO(
            @NonNull UUID problemId,
            @NonNull Severity severity,
            @NonNull String severityText,
            @Nullable String summary) {}

    /** An element of the board that the check cites. A host names it by {@code label}. */
    public record HostBoardCitationDTO(
            @NonNull String elementId,

            @Schema(description = "The element as the reviewed board named it.") @Nullable
            String label) {}
}
