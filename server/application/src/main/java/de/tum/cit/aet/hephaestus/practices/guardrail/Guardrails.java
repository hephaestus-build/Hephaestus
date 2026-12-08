package de.tum.cit.aet.hephaestus.practices.guardrail;

import de.tum.cit.aet.hephaestus.practices.guardrail.GuardrailRefusal.Reason;
import de.tum.cit.aet.hephaestus.practices.spi.ResultOutcome;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * The four guardrails of a copy on the work (ADR 0121 decision 7), in their order: the destination rules, the
 * observation references, the required problems and the Markdown sanitization. Each reads only its arguments and
 * returns its refusal, or nothing. The first refusal decides, and nothing is stored.
 */
public final class Guardrails {
    private Guardrails() {}

    /** What the guardrails decided about one copy. */
    public sealed interface Verdict {
        /** @param parts the copy's texts, sanitized, in the copy's order */
        record Passed(List<String> parts) implements Verdict {
            public Passed {
                parts = List.copyOf(parts);
            }
        }

        record Refused(GuardrailRefusal refusal) implements Verdict {}
    }

    public static Verdict check(WorkCopyFacts facts, ComposedCopy copy) {
        var eligible = EligibleSet.of(facts);
        var refusal = destination(facts, eligible)
                .or(() -> references(facts, eligible, copy))
                .or(() -> requiredProblems(eligible, copy));
        if (refusal.isPresent()) return new Verdict.Refused(refusal.get());
        var sanitized = new ArrayList<String>();
        for (int index = 0; index < copy.parts().size(); index++) {
            String text = CopyMarkdown.sanitize(copy.parts().get(index).text(), facts.linkHosts());
            if (text.isBlank())
                return new Verdict.Refused(new GuardrailRefusal(Reason.EMPTY_AFTER_SANITIZE, part(index)));
            sanitized.add(text);
        }
        return new Verdict.Passed(sanitized);
    }

    /** The work takes a copy now, and at least one problem of the review may appear on it. */
    static Optional<GuardrailRefusal> destination(WorkCopyFacts facts, EligibleSet eligible) {
        var stop = facts.workStop();
        if (stop != null) return Optional.of(new GuardrailRefusal(Reason.WORK_INELIGIBLE, stop.name()));
        if (eligible.isEmpty()) return Optional.of(new GuardrailRefusal(Reason.NOTHING_FOR_THE_WORK, "the review"));
        return Optional.empty();
    }

    /**
     * Each cited problem is in the eligible set and readable by the work's readers, each statement matches the rows,
     * and the public history that the copy was composed from still holds.
     */
    static Optional<GuardrailRefusal> references(WorkCopyFacts facts, EligibleSet eligible, ComposedCopy copy) {
        var publication = facts.publicationStop();
        if (publication != null)
            return Optional.of(new GuardrailRefusal(Reason.PUBLICATION_CHANGED, publication.name()));
        var known = new HashMap<UUID, ObservedProblem>();
        facts.problems().forEach(problem -> known.put(problem.problemId(), problem));
        for (var part : copy.parts())
            for (UUID cited : part.cites()) {
                if (eligible.find(cited).isPresent()) continue;
                var problem = known.get(cited);
                var reason = problem != null && !problem.readableOnWork()
                        ? Reason.NOT_READABLE_ON_WORK
                        : Reason.OUTSIDE_ELIGIBLE_SET;
                return Optional.of(new GuardrailRefusal(reason, cited.toString()));
            }
        var outcomes = new HashMap<UUID, ResultOutcome>();
        eligible.problems().forEach(problem -> outcomes.put(problem.resultId(), problem.outcome()));
        for (var statement : copy.statements()) {
            boolean holds = switch (statement) {
                case ComposedCopy.Statement.Outcome outcome -> outcome.outcome() == outcomes.get(outcome.resultId());
                case ComposedCopy.Statement.Delivery delivery ->
                    delivery.state() == facts.earlierCopies().get(delivery.copyId());
            };
            if (!holds)
                return Optional.of(new GuardrailRefusal(Reason.STATEMENT_CONTRADICTS_FACTS, subject(statement)));
        }
        return Optional.empty();
    }

    /**
     * The copy states every Critical and Major problem of the eligible set, each with its stored label and statement
     * word for word in the part that first cites it, before it cites any problem of lower severity.
     */
    static Optional<GuardrailRefusal> requiredProblems(EligibleSet eligible, ComposedCopy copy) {
        var firstPart = new LinkedHashMap<UUID, Integer>();
        for (int index = 0; index < copy.parts().size(); index++)
            for (UUID cited : copy.parts().get(index).cites()) firstPart.putIfAbsent(cited, index);
        var order = new ArrayList<>(firstPart.keySet());
        int firstLower = order.size();
        for (int position = 0; position < order.size(); position++) {
            var problem = eligible.find(order.get(position));
            if (problem.isPresent() && !EligibleSet.required(problem.get())) {
                firstLower = position;
                break;
            }
        }
        Map<UUID, Integer> positions = new HashMap<>();
        for (int position = 0; position < order.size(); position++) positions.put(order.get(position), position);
        for (var problem : eligible.required()) {
            Integer position = positions.get(problem.problemId());
            String id = problem.problemId().toString();
            if (position == null) return Optional.of(new GuardrailRefusal(Reason.REQUIRED_PROBLEM_MISSING, id));
            if (position > firstLower) return Optional.of(new GuardrailRefusal(Reason.REQUIRED_PROBLEM_NOT_FIRST, id));
            String text = copy.parts()
                    .get(Objects.requireNonNull(firstPart.get(problem.problemId())))
                    .text();
            if (!text.contains(problem.label()) || !text.contains(problem.statement()))
                return Optional.of(new GuardrailRefusal(Reason.REQUIRED_PROBLEM_NOT_VERBATIM, id));
        }
        return Optional.empty();
    }

    private static String subject(ComposedCopy.Statement statement) {
        return switch (statement) {
            case ComposedCopy.Statement.Outcome outcome -> "result " + outcome.resultId();
            case ComposedCopy.Statement.Delivery delivery -> "copy " + delivery.copyId();
        };
    }

    private static String part(int index) {
        return "parts[" + index + "]";
    }
}
