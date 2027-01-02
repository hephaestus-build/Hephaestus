package de.tum.cit.aet.hephaestus.reviews.runs.host.dto;

import de.tum.cit.aet.hephaestus.platform.web.MentoringCopy;
import de.tum.cit.aet.hephaestus.platform.web.OpenWireCode;
import de.tum.cit.aet.hephaestus.reviews.checks.BoardFindingsRepository.Answered;
import de.tum.cit.aet.hephaestus.reviews.runs.reviewoutput.BoardReviewReads.BoardCheck;
import de.tum.cit.aet.hephaestus.reviews.runs.reviewoutput.BoardReviewReads.BoardFinding;
import de.tum.cit.aet.hephaestus.reviews.runs.reviewoutput.BoardReviewReads.Citation;
import de.tum.cit.aet.hephaestus.reviews.runs.reviewoutput.BoardReviewReads.Detail;
import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.StringJoiner;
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

        @NonNull List<HostBoardCheckDTO> checks,
        @NonNull List<HostBoardFindingDTO> findings,

        @Schema(
                description =
                        "What the review did not read, as a host shows it. Absent when Hephaestus knows of nothing"
                                + " that it left out, or when the review has no checks.")
        @Nullable
        String notReadText) {

    public static HostBoardReviewDTO from(Detail detail) {
        return new HostBoardReviewDTO(
                HostBoardReviewSummaryDTO.from(detail.review()),
                detail.checks().isEmpty()
                        ? text("no-checks", detail.review().status().name())
                        : null,
                detail.checks().stream().map(HostBoardCheckDTO::from).toList(),
                detail.findings().stream().map(HostBoardFindingDTO::from).toList(),
                detail.notRead());
    }

    @OpenWireCode
    @Schema(name = "HostCheckOutcome")
    public enum Outcome {
        MET,
        PARTLY_MET,
        NOT_MET,
        DOES_NOT_APPLY,
        COULD_NOT_DETERMINE
    }

    @OpenWireCode
    @Schema(name = "HostFindingSeverity")
    public enum Severity {
        CRITICAL,
        MAJOR,
        MINOR
    }

    /** The catalog text for one name of the status, outcome or severity sets, or why a review shows no check. */
    public static String text(String group, String name) {
        return MentoringCopy.text(
                "host.review." + group + "." + name.toLowerCase(Locale.ROOT).replace('_', '-'));
    }

    public record HostBoardCheckDTO(
            @NonNull UUID checkId,
            @NonNull String question,

            @Schema(
                    description = "How the answer compares with what the question expects. Absent for an answer to a"
                            + " question that expects nothing, such as a count.")
            @Nullable
            Outcome outcome,

            @Schema(description = "The answer, as a host shows it") @NonNull
            String answerText,

            @Nullable String explanation,
            @NonNull Instant recordedAt,
            @NonNull List<HostBoardCitationDTO> citations) {

        static HostBoardCheckDTO from(BoardCheck found) {
            var answer = found.answer();
            var outcome = outcome(answer);
            return new HostBoardCheckDTO(
                    answer.checkId(),
                    answer.question(),
                    outcome,
                    answerText(answer, outcome),
                    answer.explanation(),
                    answer.recordedAt(),
                    found.citations().stream().map(HostBoardCitationDTO::from).toList());
        }

        private static @Nullable Outcome outcome(Answered answer) {
            return switch (answer.status()) {
                case "NOT_APPLICABLE" -> Outcome.DOES_NOT_APPLY;
                case "INCONCLUSIVE" -> Outcome.COULD_NOT_DETERMINE;
                default -> answer.standing() == null ? null : Outcome.valueOf(answer.standing());
            };
        }

        private static String answerText(Answered answer, @Nullable Outcome outcome) {
            if (answer.label() != null) return answer.label();
            if (answer.value() == null)
                return text("outcome", Objects.requireNonNull(outcome).name());
            var text = new StringJoiner(" ").add(number(answer.value()));
            if (answer.total() != null) text.add("of").add(number(answer.total()));
            if (answer.unit() != null) text.add(answer.unit());
            return text.toString();
        }

        private static String number(BigDecimal value) {
            return value.stripTrailingZeros().toPlainString();
        }
    }

    /** Something good or something to change that the review found on the board. */
    public record HostBoardFindingDTO(
            @NonNull UUID findingVersionId,

            @Schema(description = "How much it matters. Absent for something good.") @Nullable
            Severity severity,

            @Nullable String severityText,
            @NonNull String statement,

            @Schema(description = "Why it matters") @Nullable
            String explanation,

            @Schema(description = "The checks of the review that it explains") @NonNull
            List<UUID> checkIds,

            @NonNull List<HostBoardCitationDTO> citations) {

        static HostBoardFindingDTO from(BoardFinding one) {
            var found = one.found();
            return new HostBoardFindingDTO(
                    found.versionId(),
                    found.severity() == null ? null : Severity.valueOf(found.severity()),
                    found.severity() == null ? null : text("severity", found.severity()),
                    found.statement(),
                    found.explanation(),
                    one.checkIds(),
                    one.citations().stream().map(HostBoardCitationDTO::from).toList());
        }
    }

    /** An element of the board that a check or a finding cites. A host names it by {@code label}. */
    public record HostBoardCitationDTO(
            @NonNull String elementId,

            @Schema(description = "The element as the reviewed board named it.") @Nullable
            String label) {
        static HostBoardCitationDTO from(Citation citation) {
            return new HostBoardCitationDTO(citation.elementId(), citation.label());
        }
    }
}
