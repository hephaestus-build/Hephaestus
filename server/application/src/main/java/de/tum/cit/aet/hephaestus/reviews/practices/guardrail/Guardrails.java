package de.tum.cit.aet.hephaestus.reviews.practices.guardrail;

import de.tum.cit.aet.hephaestus.reviews.practices.guardrail.GuardrailRefusal.Reason;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ResultOutcome;
import java.text.BreakIterator;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * The four guardrails of a copy on the work (ADR 0121 decision 7), in their order: the destination rules, the
 * observation references, the required problems and the Markdown sanitization. Each reads only its arguments and
 * returns its refusal, or nothing. The first refusal decides, and nothing is stored.
 */
public final class Guardrails {
    // Joins the visible text of two parts, so that no label spans the end of one part and the start of the next.
    private static final String BETWEEN_PARTS = "\n\n";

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
        return check(facts, copy, CopyMarkdown.PASSES);
    }

    static Verdict check(WorkCopyFacts facts, ComposedCopy copy, int passes) {
        var eligible = EligibleSet.of(facts);
        var refusal = destination(facts, eligible).or(() -> references(facts, eligible, copy));
        if (refusal.isPresent()) return new Verdict.Refused(refusal.get());
        var sanitized = new ArrayList<String>();
        for (int index = 0; index < copy.parts().size(); index++) {
            var text = CopyMarkdown.sanitize(copy.parts().get(index).text(), facts.linkHosts(), passes);
            if (text.isEmpty())
                return new Verdict.Refused(new GuardrailRefusal(Reason.MARKDOWN_UNSETTLED, part(index)));
            sanitized.add(text.get());
        }
        var required = requiredProblems(eligible, copy, sanitized);
        if (required.isPresent()) return new Verdict.Refused(required.get());
        for (int index = 0; index < sanitized.size(); index++)
            if (sanitized.get(index).isBlank())
                return new Verdict.Refused(new GuardrailRefusal(Reason.EMPTY_AFTER_SANITIZE, part(index)));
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
                case ComposedCopy.Statement.Outcome outcome ->
                    outcomes.containsKey(outcome.resultId()) && outcome.outcome() == outcomes.get(outcome.resultId());
                case ComposedCopy.Statement.Delivery delivery ->
                    facts.earlierCopies().containsKey(delivery.copyId())
                            && delivery.state() == facts.earlierCopies().get(delivery.copyId());
            };
            if (!holds)
                return Optional.of(new GuardrailRefusal(Reason.STATEMENT_CONTRADICTS_FACTS, subject(statement)));
        }
        return Optional.empty();
    }

    /**
     * Reads what a reader of the sanitized copy sees. The copy states every Critical and Major problem of the eligible
     * set. The part that first cites the problem shows its stored label and statement word for word, the label on its
     * own and not only inside the statement, where strikethrough may not strike them. In the text, that label comes
     * before every problem of lower severity, whatever the order of the citations.
     *
     * <p>A problem of lower severity stands where its label first shows outside the required problems' words. When its
     * label does not show, it stands at the start of the first part that cites it, unless that part also cites a
     * required problem: the text cannot place it there.
     */
    static Optional<GuardrailRefusal> requiredProblems(
            EligibleSet eligible, ComposedCopy copy, List<String> sanitized) {
        var parts = copy.parts();
        var visible = new ArrayList<CopyMarkdown.Shown>();
        var offsets = new ArrayList<Integer>();
        var whole = new StringBuilder();
        for (String text : sanitized) {
            if (!whole.isEmpty()) whole.append(BETWEEN_PARTS);
            offsets.add(whole.length());
            var shown = CopyMarkdown.visible(text);
            visible.add(shown);
            whole.append(shown.text());
        }
        var firstPart = new HashMap<UUID, Integer>();
        for (int index = 0; index < parts.size(); index++)
            for (UUID cited : parts.get(index).cites()) firstPart.putIfAbsent(cited, index);

        var required = eligible.required();
        var covered = new ArrayList<int[]>();
        var positions = new HashMap<UUID, Integer>();
        for (var problem : required) {
            String id = problem.problemId().toString();
            Integer part = firstPart.get(problem.problemId());
            if (part == null) return Optional.of(new GuardrailRefusal(Reason.REQUIRED_PROBLEM_MISSING, id));
            String label = CopyMarkdown.stored(problem.label());
            String statement = CopyMarkdown.stored(problem.statement());
            var text = visible.get(part);
            var statements = standing(text, statement);
            int own = firstOutside(standing(text, label), statements);
            // A statement that shows no text, such as only an image, asks for no words; its label still must show.
            if ((statements.isEmpty() && !statement.isEmpty()) || own < 0)
                return Optional.of(new GuardrailRefusal(Reason.REQUIRED_PROBLEM_NOT_VERBATIM, id));
            int offset = offsets.get(part);
            positions.put(problem.problemId(), offset + own);
            covered.add(new int[] {offset + own, offset + own + label.length()});
            statements.forEach(span -> covered.add(new int[] {offset + span[0], offset + span[1]}));
        }

        int firstLower = Integer.MAX_VALUE;
        for (var problem : eligible.problems()) {
            if (EligibleSet.required(problem)) continue;
            // Struck text counts here: GitHub may show text that the over-approximation strikes.
            int shownAt = firstOutside(occurrences(whole.toString(), CopyMarkdown.stored(problem.label())), covered);
            if (shownAt >= 0) firstLower = Math.min(firstLower, shownAt);
            Integer part = firstPart.get(problem.problemId());
            if (part != null
                    && parts.get(part).cites().stream()
                            .noneMatch(id -> eligible.find(id)
                                    .filter(EligibleSet::required)
                                    .isPresent())) firstLower = Math.min(firstLower, offsets.get(part));
        }
        for (var problem : required)
            if (Objects.requireNonNull(positions.get(problem.problemId())) >= firstLower)
                return Optional.of(new GuardrailRefusal(
                        Reason.REQUIRED_PROBLEM_NOT_FIRST, problem.problemId().toString()));
        return Optional.empty();
    }

    /**
     * Each span of the visible text that holds {@code needle} at a word boundary on both sides, and that strikethrough
     * may not strike: there the reader sees the stored words and no others. The boundaries are Unicode's (UAX #29): a
     * letter or digit beside another makes one word, so `15` does not hold `5` and `main.x` does not hold `main.`, a
     * mark or joiner belongs to the character before it, and `。詳` holds `。`.
     */
    private static List<int[]> standing(CopyMarkdown.Shown shown, String needle) {
        String text = shown.text();
        var words = BreakIterator.getWordInstance(Locale.ROOT);
        words.setText(text);
        return occurrences(text, needle).stream()
                .filter(at -> boundary(text, words, at[0]) && boundary(text, words, at[1]))
                .filter(at -> !shown.strikes(at[0], at[1]))
                .toList();
    }

    /** The JDK's tables miss letters outside the Basic Multilingual Plane, such as `𝐀`, so code points decide too. */
    private static boolean boundary(String text, BreakIterator words, int at) {
        if (at == 0 || at == text.length()) return true;
        return words.isBoundary(at)
                && !(Character.isLetterOrDigit(text.codePointBefore(at))
                        && Character.isLetterOrDigit(text.codePointAt(at)));
    }

    /** Each span of {@code text} that holds {@code needle}. */
    private static List<int[]> occurrences(String text, String needle) {
        var spans = new ArrayList<int[]>();
        if (needle.isEmpty()) return spans;
        for (int at = text.indexOf(needle); at >= 0; at = text.indexOf(needle, at + 1))
            spans.add(new int[] {at, at + needle.length()});
        return spans;
    }

    /** Where the first of {@code found} lies outside every span; -1 when none does. */
    private static int firstOutside(List<int[]> found, List<int[]> spans) {
        for (int[] at : found) if (spans.stream().noneMatch(span -> at[0] < span[1] && span[0] < at[1])) return at[0];
        return -1;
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
