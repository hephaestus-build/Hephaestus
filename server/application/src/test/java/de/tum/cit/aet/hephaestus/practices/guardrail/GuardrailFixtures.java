package de.tum.cit.aet.hephaestus.practices.guardrail;

import de.tum.cit.aet.hephaestus.practices.spi.FeedbackMode;
import de.tum.cit.aet.hephaestus.practices.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.practices.spi.Severity;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Observations of one review of one person's pull request, and the copies a composer could write about them. */
final class GuardrailFixtures {
    static final UUID REVIEW = UUID.randomUUID();
    static final long DEVELOPER = 41L;
    static final String VERSION = "4b825dc642cb6eb9a060e54bf8d69288fbee4904";
    static final Set<String> HOSTS = Set.of("github.com", "hephaestus.example");

    private GuardrailFixtures() {}

    static ObservedProblem problem(Severity severity, String label) {
        return of(REVIEW, DEVELOPER, severity, label);
    }

    static ObservedProblem of(UUID review, long developer, Severity severity, String label) {
        return new ObservedProblem(
                UUID.randomUUID(),
                UUID.randomUUID(),
                review,
                developer,
                VERSION,
                FeedbackMode.AUTOMATIC,
                ResultOutcome.NOT_MET,
                true,
                false,
                severity,
                label,
                // A statement of its own words, so that a copy cannot repeat the label through the statement.
                "Finding " + Integer.toHexString(label.hashCode()) + ": the cited lines show it.");
    }

    static ObservedProblem mode(ObservedProblem p, FeedbackMode mode) {
        return new ObservedProblem(
                p.problemId(),
                p.resultId(),
                p.reviewId(),
                p.developerId(),
                p.version(),
                mode,
                p.outcome(),
                p.readableOnWork(),
                p.excluded(),
                p.severity(),
                p.label(),
                p.statement());
    }

    static ObservedProblem outcome(ObservedProblem p, ResultOutcome outcome) {
        return new ObservedProblem(
                p.problemId(),
                p.resultId(),
                p.reviewId(),
                p.developerId(),
                p.version(),
                p.mode(),
                outcome,
                p.readableOnWork(),
                p.excluded(),
                p.severity(),
                p.label(),
                p.statement());
    }

    static ObservedProblem unreadable(ObservedProblem p) {
        return new ObservedProblem(
                p.problemId(),
                p.resultId(),
                p.reviewId(),
                p.developerId(),
                p.version(),
                p.mode(),
                p.outcome(),
                false,
                p.excluded(),
                p.severity(),
                p.label(),
                p.statement());
    }

    static ObservedProblem excluded(ObservedProblem p) {
        return new ObservedProblem(
                p.problemId(),
                p.resultId(),
                p.reviewId(),
                p.developerId(),
                p.version(),
                p.mode(),
                p.outcome(),
                p.readableOnWork(),
                true,
                p.severity(),
                p.label(),
                p.statement());
    }

    static WorkCopyFacts facts(ObservedProblem... problems) {
        return new WorkCopyFacts(REVIEW, DEVELOPER, VERSION, null, null, List.of(problems), Map.of(), HOSTS);
    }

    /** A part that states each problem as the guardrails require: its label, then its statement. */
    static ComposedCopy.Part stating(ObservedProblem... problems) {
        var text = new StringBuilder();
        for (var problem : problems)
            text.append("**")
                    .append(problem.label())
                    .append("**\n\n")
                    .append(problem.statement())
                    .append("\n\n");
        return new ComposedCopy.Part(cites(problems), text.toString());
    }

    static ComposedCopy.Part part(String text, ObservedProblem... cited) {
        return new ComposedCopy.Part(cites(cited), text);
    }

    static ComposedCopy copy(ComposedCopy.Part... parts) {
        return new ComposedCopy(List.of(parts), List.of());
    }

    static GuardrailRefusal refusal(Guardrails.Verdict verdict) {
        if (verdict instanceof Guardrails.Verdict.Refused refused) return refused.refusal();
        throw new AssertionError("Expected a refusal, got " + verdict);
    }

    private static List<UUID> cites(ObservedProblem... problems) {
        return Arrays.stream(problems).map(ObservedProblem::problemId).toList();
    }
}
