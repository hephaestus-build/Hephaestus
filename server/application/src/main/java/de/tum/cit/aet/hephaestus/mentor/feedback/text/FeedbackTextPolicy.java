package de.tum.cit.aet.hephaestus.mentor.feedback.text;

import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCompositionTrace;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCompositionTrace.CopySupport;
import de.tum.cit.aet.hephaestus.platform.security.CredentialForm;
import de.tum.cit.aet.hephaestus.reviews.spi.AdmittedResultSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceCitation;
import de.tum.cit.aet.hephaestus.work.evidence.HiddenCharacters;
import de.tum.cit.aet.hephaestus.work.evidence.NumberWords;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.commonmark.node.AbstractVisitor;
import org.commonmark.node.Code;
import org.commonmark.node.HardLineBreak;
import org.commonmark.node.Heading;
import org.commonmark.node.HtmlBlock;
import org.commonmark.node.HtmlInline;
import org.commonmark.node.Image;
import org.commonmark.node.Link;
import org.commonmark.node.Paragraph;
import org.commonmark.node.SoftLineBreak;
import org.commonmark.node.Text;
import org.commonmark.parser.Parser;
import org.jspecify.annotations.Nullable;

/**
 * The text policy for model-written feedback on every destination. Hephaestus places line notes and adds its own
 * links, so a composed text carries no link that a cited quote of the work did not supply, no provider mention, no raw
 * HTML, no image and no hidden or bidirectional control character. It states a number only when a cited quote, an
 * observation that this text rests on, or a count that the server verified has it: feedback says nothing beyond its
 * observations, and a wrong number about a person's own work costs trust. The rule reads each number by itself, and it
 * does not prove that the observation is right.
 * Nor does a text repeat a key, token or password of a known form that the work holds: a comment, a message and a page
 * live longer than the committed secret. Code spans and code blocks render as text, so they may quote code; Slack
 * syntax and a credential are refused in them too. Delivery still sanitizes each copy for its provider
 * ({@code ScmFeedbackFormatter}); this policy refuses the text before anything is prepared.
 */
public final class FeedbackTextPolicy {
    public enum Rule {
        CREDENTIAL,
        HIDDEN_CHARACTER,
        MENTION,
        HTML,
        IMAGE,
        LINK,
        COUNT
    }

    /**
     * The rule that a text broke, the field of the piece that holds it, such as {@code notes[1]}, and what the model
     * must rewrite. For each rule the correction can name numbers of a person's feedback, so it goes only to the model
     * that wrote them. {@code kind} names the kind of a refused credential, such as "GitHub token", never its value;
     * every other rule has none.
     */
    public record Refusal(Rule rule, String field, @Nullable String kind, String correction) {
        /** For a log: without the correction. */
        @Override
        public String toString() {
            return rule + (kind == null ? "" : " (" + kind + ")") + " in " + field;
        }
    }

    /**
     * One model-written text and the words of the observations that it rests on. Only this text may state their numbers:
     * an observation that another text of the review rests on supplies none.
     */
    public record ComposedText(String body, List<String> observations) {
        public ComposedText {
            observations = List.copyOf(observations);
        }
    }

    private static final Parser MARKDOWN = Parser.builder().build();

    // Slack user, group, channel and broadcast syntax. No feedback needs to quote it, even in code.
    private static final Pattern SLACK_SYNTAX = Pattern.compile("<[@#!][^<>\\s]*>");

    // A GitHub or GitLab user, team or group mention. An e-mail address is not one.
    private static final Pattern MENTION = Pattern.compile("(?<![A-Za-z0-9_])@[A-Za-z0-9]");

    // GitHub and GitLab turn a bare web address into a link, also right after emphasis marks such as `_` or `*`.
    private static final Pattern BARE_LINK =
            Pattern.compile("(?i)(?<![\\p{L}\\p{N}])(?:https?://|ftp://|www\\.)[^\\s<>\"'`\\\\]+");

    // An item reference such as `#5`, or `!12` for a GitLab merge request: the item's number, not a count.
    private static final Pattern ITEM_REFERENCE = Pattern.compile("[#!]\\p{N}+");

    private static final String GAP = "[\\s\\p{Z}]";
    // A hyphen, also one that breaks no line, an en dash, or a minus sign.
    private static final String DASH = "[\\u2010-\\u2013\\u2212-]";

    // A zero that stands alone. In `0.5`, `0 %`, `0 - 5`, `0 to 5`, `0/5` or `0 of 5` it is part of a measure and stays
    // a count.
    private static final Pattern LONE_ZERO = Pattern.compile("(?iu)(?<![\\p{L}\\p{N}])(?<!\\p{N}[.,:])"
            + "(?<!\\p{N}" + GAP + "{0,3}(?:/|" + DASH + ")" + GAP + "{0,3})"
            + "(?<!\\p{N}" + GAP + "{1,3}to" + GAP + "{1,3})(?<!between" + GAP + "{1,3})(?:0|zero)"
            + "(?![\\p{L}\\p{N}]|[.,:]\\p{N}|" + GAP + "*(?:%|/|" + DASH + GAP + "*\\p{N}"
            + "|(?:" + DASH + GAP + "*)?(?:to|of|out(?:" + GAP + "|" + DASH + ")+of|percent|per" + GAP
            + "+cent)(?![\\p{L}\\p{N}])))");

    // A numeral as a text writes it, with its decimals, thousands and letters: `7.25`, `1,200` or `v2.5`.
    private static final Pattern NUMERAL =
            Pattern.compile("(?<![\\p{L}\\p{N}])[\\p{L}\\p{N}]*\\p{N}[\\p{L}\\p{N}]*(?:[.,]\\p{N}[\\p{L}\\p{N}]*)*");

    private final List<AdmittedResultSnapshot> results;
    private final Supplier<Stream<String>> quotes;
    private @Nullable Set<String> supplied;
    private @Nullable Set<String> suppliedCounts;

    /**
     * The policy of a text composed from these results: their cited quotes supply its links. A result outside the list
     * supplies no number either, also when a piece rests on it.
     */
    public FeedbackTextPolicy(List<AdmittedResultSnapshot> results) {
        this(
                results,
                () -> results.stream()
                        .flatMap(row -> Stream.concat(
                                row.candidate().evidence().citations().stream(),
                                row.problems().stream().flatMap(problem -> problem.candidate().citations().stream())))
                        .map(EvidenceCitation::quote));
    }

    private FeedbackTextPolicy(List<AdmittedResultSnapshot> results, Supplier<Stream<String>> quotes) {
        this.results = List.copyOf(results);
        this.quotes = quotes;
    }

    /**
     * The policy of a writer that may read only these quotes, such as the work-place composer: a link that no other
     * quote supplies stays refused, also when another result of the review quoted it.
     */
    public static FeedbackTextPolicy suppliedBy(Collection<String> quotes) {
        var copy = List.copyOf(quotes);
        return new FeedbackTextPolicy(List.of(), copy::stream);
    }

    /**
     * The first model-written text of the piece that breaks a rule, or null when the piece may be prepared.
     *
     * @param verified counts that the server computed from the review's own rows, such as the number of items that a
     *     practice page pattern spans
     */
    @Nullable
    public Refusal refusal(ComposedFeedback piece, Set<String> verified) {
        var texts = new LinkedHashMap<String, ComposedText>();
        String summary = piece.summary();
        var main = support(piece, copy -> copy.kind() != FeedbackCopyKind.LINE_NOTE);
        if (summary != null) texts.put("summary", new ComposedText(summary, observations(main)));
        for (int index = 0; index < piece.notes().size(); index++) {
            int position = index + (summary == null ? 0 : 1);
            var noted =
                    support(piece, copy -> copy.kind() == FeedbackCopyKind.LINE_NOTE && copy.position() == position);
            texts.put(
                    "notes[" + index + "]",
                    new ComposedText(piece.notes().get(index).body(), observations(noted)));
        }
        var page = piece.page();
        if (page != null) {
            var observations = observations(main);
            texts.put("page.title", new ComposedText(page.title(), observations));
            texts.put("page.body", new ComposedText(page.body(), observations));
            texts.put("page.nextStep", new ComposedText(page.nextStep(), observations));
        }
        return refusal(texts, verified);
    }

    /** The results of this policy that the piece's matching copies rest on. */
    private List<AdmittedResultSnapshot> support(ComposedFeedback piece, Predicate<CopySupport> copies) {
        var ids = piece.trace().copies().stream()
                .filter(copies)
                .flatMap(copy -> copy.basedOn().stream())
                .map(FeedbackCompositionTrace.Support::resultId)
                .collect(Collectors.toUnmodifiableSet());
        return results.stream().filter(row -> ids.contains(row.id())).toList();
    }

    private static List<String> observations(List<AdmittedResultSnapshot> support) {
        return support.stream()
                .flatMap(row -> Stream.concat(
                        Stream.of(row.candidate().summary(), row.candidate().explanation()),
                        row.problems().stream()
                                .flatMap(problem -> Stream.of(
                                        problem.candidate().summary(),
                                        problem.candidate().explanation()))))
                .toList();
    }

    /** The first model-written text, by its field such as {@code notes[1]}, that breaks a rule; null when none does. */
    @Nullable
    public Refusal refusal(Map<String, ComposedText> textsByField) {
        return refusal(textsByField, Set.of());
    }

    /** As {@link #refusal(Map)}, with counts that the server computed from the review's own rows. */
    @Nullable
    public Refusal refusal(Map<String, ComposedText> textsByField, Set<String> verified) {
        for (var text : textsByField.entrySet()) {
            var rule = broken(text.getValue(), verified);
            if (rule == null) continue;
            String body = text.getValue().body();
            String kind = rule == Rule.CREDENTIAL
                    ? credential(body, Reading.of(body))
                            .map(CredentialForm::label)
                            .orElse(null)
                    : null;
            var numbers = countCorrection(textsByField, verified);
            if (rule != Rule.COUNT) numbers = (correction(rule.name(), text.getKey(), kind) + " " + numbers).strip();
            return new Refusal(rule, text.getKey(), kind, numbers);
        }
        return null;
    }

    /**
     * Names every number of every text at once, also when another rule is broken first, because the model has only a few
     * tries. A text that repeats a credential gives none, because a number of it can be a part of the value. Empty when
     * each number has a source.
     */
    private String countCorrection(Map<String, ComposedText> textsByField, Set<String> verified) {
        var correction = new StringBuilder();
        textsByField.forEach((field, text) -> {
            var read = Reading.of(text.body());
            if (credential(text.body(), read).isPresent()) return;
            var numbers = written(unsupplied(text, read, verified), read.prose.toString())
                    .collect(Collectors.toCollection(LinkedHashSet::new));
            if (!numbers.isEmpty())
                correction
                        .append(' ')
                        .append(named(field))
                        .append(": ")
                        .append(String.join("; ", numbers))
                        .append('.');
        });
        return correction.isEmpty()
                ? ""
                : "Neither a cited quote nor the observation that the text rests on has these numbers." + correction
                        + " Leave each number out, or state only a number that one of these has.";
    }

    /** These counts as the text writes them: {@code 7.25} for {@code 25}, and {@code 21} for "twenty-one". */
    private static Stream<String> written(Set<String> counts, String prose) {
        String counting = counting(prose);
        var numerals = NUMERAL.matcher(counting)
                .results()
                .map(MatchResult::group)
                .filter(numeral -> counted(numeral).anyMatch(counts::contains));
        var words = counted(NUMERAL.matcher(counting).replaceAll(" x ")).filter(counts::contains);
        return Stream.concat(numerals, words);
    }

    /** The words of a correction without numbers, for a {@link Rule} name or for {@code ONLY_REVIEW_TERMS}. */
    static String correction(String rule, String field, @Nullable String kind) {
        String broken = switch (rule) {
            case "CREDENTIAL" ->
                "repeats a key, token or password" + (kind == null ? "" : " (" + kind + ")")
                        + ". Leave its value out. Name its kind, and write its place in backticks, such as `Config.java:12`";
            case "LINK" -> "has a link that no cited quote supplies. Write no links: Hephaestus adds its own";
            case "MENTION" ->
                "has an @-mention or Slack mention. Mention no one, and put code such as `@Override` in backticks";
            case "HTML" -> "has raw HTML. Put code such as `List<String>` in backticks";
            case "IMAGE" -> "has an image. Write no images";
            case "HIDDEN_CHARACTER" -> "has a hidden or direction-changing character. Remove it";
            case "ONLY_REVIEW_TERMS" ->
                "has only sentences with internal review terms, such as a severity or a threshold, which Hephaestus removes. Say what to change in the work";
            default -> "breaks the feedback text rules";
        };
        return named(field) + " " + broken + ".";
    }

    private static String named(String field) {
        if (field.equals("summary")) return "The summary";
        if (field.startsWith("notes[") && field.endsWith("]"))
            return "Inline note " + (Integer.parseInt(field.substring(6, field.length() - 1)) + 1);
        return "The card's " + (field.equals("page.nextStep") ? "next step" : field.replaceFirst("^page\\.", ""));
    }

    /** The first rule that the text breaks, or null when it may be prepared. */
    @Nullable
    Rule broken(String text) {
        return broken(new ComposedText(text, List.of()), Set.of());
    }

    @Nullable
    private Rule broken(ComposedText composed, Set<String> verified) {
        String text = composed.body();
        var read = Reading.of(text);
        if (credential(text, read).isPresent()) return Rule.CREDENTIAL;
        if (HiddenCharacters.hides(text)) return Rule.HIDDEN_CHARACTER;
        if (SLACK_SYNTAX.matcher(text).find()) return Rule.MENTION;
        // CommonMark decodes character references outside code, so `&#x202E;` renders the character the raw scan
        // missed.
        if (HiddenCharacters.hides(read.prose.toString())) return Rule.HIDDEN_CHARACTER;
        if (read.html) return Rule.HTML;
        if (read.image) return Rule.IMAGE;
        if (MENTION.matcher(read.prose).find()) return Rule.MENTION;
        if (!read.links.isEmpty() && !supplied().containsAll(read.links)) return Rule.LINK;
        return unsupplied(composed, read, verified).isEmpty() ? null : Rule.COUNT;
    }

    /** The counts that the text states and that nothing supplies, in the order of the text. */
    private Set<String> unsupplied(ComposedText composed, Reading read, Set<String> verified) {
        var counts = statedCounts(read.prose.toString());
        counts.removeAll(verified);
        if (!counts.isEmpty()) counts.removeAll(suppliedCounts());
        if (!counts.isEmpty()) counts.removeAll(countsOf(composed.observations().stream()));
        return counts;
    }

    /** A credential as written, or as rendered: {@code ghp\_…} and {@code ghp_**…**} show the reader the whole token. */
    private static Optional<CredentialForm> credential(String text, Reading read) {
        return CredentialForm.in(text).or(() -> CredentialForm.in(read.prose.toString()));
    }

    /** The links in the verified quotes that the policy's results and their problems cite. */
    private Set<String> supplied() {
        var known = supplied;
        if (known == null) {
            known = quotes.get()
                    .flatMap(quote -> Reading.of(quote).links.stream())
                    .collect(Collectors.toUnmodifiableSet());
            supplied = known;
        }
        return known;
    }

    /**
     * The counts in the verified quotes, also inside a quote's code and in an item reference: a quote with "Closes #14"
     * supplies the 14 of "issue 14". Each number of a text needs its own source, so the 14 and the 17 of "14 of 17" can
     * come from two of them.
     */
    private Set<String> suppliedCounts() {
        var known = suppliedCounts;
        if (known == null) {
            known = countsOf(quotes.get());
            suppliedCounts = known;
        }
        return known;
    }

    private static Set<String> countsOf(Stream<String> words) {
        return words.flatMap(text -> NumberWords.counts(NumberWords.words(text)).stream())
                .map(NumberWords::value)
                .collect(Collectors.toUnmodifiableSet());
    }

    /**
     * The counts that a composed text states, such as {@code 13} or {@code fourteen}. A numeral right after {@code #}
     * or {@code !}, such as {@code #5} or {@code !12}, names an item and counts nothing. Nor does "one": it is also a
     * pronoun and a determiner ("the one that", "add one"), and "one of 17" still states 17. Nor does zero
     * alone: feedback names it as a value ("a zero amount", "exit code 0"), and "0 tests" says the same as "no tests".
     */
    private static Set<String> statedCounts(String prose) {
        return counted(counting(prose)).collect(Collectors.toCollection(LinkedHashSet::new));
    }

    /** The prose without the numbers that count nothing. */
    private static String counting(String prose) {
        return LONE_ZERO.matcher(ITEM_REFERENCE.matcher(prose).replaceAll(" ")).replaceAll(" ");
    }

    private static Stream<String> counted(String counting) {
        return NumberWords.counts(NumberWords.words(counting)).stream()
                .filter(count -> !count.equals("one"))
                .map(NumberWords::value);
    }

    /** A bare link ends before trailing punctuation, and before a closing parenthesis that it does not open. */
    private static String trimmed(String link) {
        int end = link.length();
        while (end > 0) {
            char last = link.charAt(end - 1);
            if (".,:;!?*_~]".indexOf(last) >= 0 || (last == ')' && count(link, end, ')') > count(link, end, '(')))
                end--;
            else break;
        }
        return link.substring(0, end);
    }

    private static long count(String text, int end, char wanted) {
        return text.substring(0, end).chars().filter(c -> c == wanted).count();
    }

    /** What a text renders outside code: its words, the links it makes, and whether it carries HTML or an image. */
    private static final class Reading extends AbstractVisitor {
        private final StringBuilder prose = new StringBuilder();
        private final Set<String> links = new HashSet<>();
        private boolean html;
        private boolean image;

        static Reading of(String text) {
            var read = new Reading();
            MARKDOWN.parse(text).accept(read);
            var bare = BARE_LINK.matcher(read.prose);
            while (bare.find()) read.links.add(trimmed(bare.group()));
            return read;
        }

        @Override
        public void visit(Text text) {
            prose.append(text.getLiteral());
        }

        @Override
        public void visit(Code code) {
            prose.append(' ');
        }

        @Override
        public void visit(SoftLineBreak lineBreak) {
            prose.append('\n');
        }

        @Override
        public void visit(HardLineBreak lineBreak) {
            prose.append('\n');
        }

        @Override
        public void visit(Paragraph paragraph) {
            visitChildren(paragraph);
            prose.append('\n');
        }

        @Override
        public void visit(Heading heading) {
            visitChildren(heading);
            prose.append('\n');
        }

        @Override
        public void visit(HtmlInline markup) {
            html = true;
        }

        @Override
        public void visit(HtmlBlock markup) {
            html = true;
        }

        @Override
        public void visit(Image picture) {
            image = true;
        }

        @Override
        public void visit(Link link) {
            links.add(link.getDestination());
            visitChildren(link);
        }
    }
}
