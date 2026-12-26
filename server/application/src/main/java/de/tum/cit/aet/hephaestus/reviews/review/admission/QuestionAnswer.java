package de.tum.cit.aet.hephaestus.reviews.review.admission;

import de.tum.cit.aet.hephaestus.practices.version.PracticeQuestion;
import de.tum.cit.aet.hephaestus.work.evidence.CitationSide;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * What a guarded review kept of one practice question: the answer and the lines it cites, or the host check that
 * stopped the review at this question. It keeps no quoted text: a reader sees where the answer looked, not the work.
 *
 * @param corrected whether the answer came after the one correction of its review
 * @param refused the check that the last answer failed; set only when the review stopped here, and then no answer
 */
public record QuestionAnswer(
        String key,
        @Nullable Answer answer,
        @Nullable @Size(max = 160) String summary,
        @Nullable @Size(max = 1000) String nextStep,
        @Size(max = 8) List<@Valid Location> citations,
        boolean corrected,
        @Nullable Check refused) {

    @Schema(name = "PracticeQuestionAnswer")
    public enum Answer {
        YES,
        NO,
        OPEN,
        INAPPLICABLE
    }

    /** The host check that an answer failed after its correction: its form, or the evidence of its result. */
    @Schema(name = "PracticeQuestionCheck")
    public enum Check {
        FORMAT,
        EVIDENCE
    }

    /** A cited range of lines, by its path as the review brief showed it. */
    public record Location(String path, @Nullable CitationSide side, int startLine, int endLine) {
        public Location {
            Objects.requireNonNull(path, "path");
            if (path.isBlank() || path.length() > 4096) throw new IllegalArgumentException("Invalid cited path");
            if (startLine < 1 || endLine < startLine) throw new IllegalArgumentException("Invalid cited lines");
        }
    }

    public QuestionAnswer {
        Objects.requireNonNull(key, "key");
        if (!key.matches(PracticeQuestion.KEY_PATTERN)) throw new IllegalArgumentException("Invalid question key");
        citations = List.copyOf(citations);
        if ((answer == null) == (refused == null))
            throw new IllegalArgumentException("An answer is kept, or the check that stopped it, never both");
        if (answer != null && (summary == null || summary.isBlank()))
            throw new IllegalArgumentException("An answer has a summary");
    }
}
