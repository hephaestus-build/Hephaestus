package de.tum.cit.aet.hephaestus.mentor.feedback.text;

import de.tum.cit.aet.hephaestus.platform.security.CredentialForm;
import de.tum.cit.aet.hephaestus.reviews.spi.AdmittedResultSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceCitation;
import de.tum.cit.aet.hephaestus.work.evidence.HiddenCharacters;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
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
 * HTML, no image and no hidden or bidirectional control character.
 * Nor does a text repeat a key, token or password of a known form that the work holds: a comment, a message and a page
 * live longer than the committed secret. Code spans and code blocks render as text, so they may quote code; Slack
 * syntax and a credential are refused in them too. Delivery still sanitizes each copy for its provider
 * ({@code ScmCommentFormatter}); this policy refuses the text before anything is prepared.
 */
public final class FeedbackTextPolicy {
    public enum Rule {
        CREDENTIAL,
        HIDDEN_CHARACTER,
        MENTION,
        HTML,
        IMAGE,
        LINK
    }

    /**
     * The rule that a text broke, the field of the piece that holds it, such as {@code notes[1]}, and what the model
     * must rewrite. {@code kind} names the kind of a refused credential, such as "GitHub token", never its value;
     * every other rule has none.
     */
    public record Refusal(Rule rule, String field, @Nullable String kind, String correction) {
        /** For a log: without the correction. */
        @Override
        public String toString() {
            return rule + (kind == null ? "" : " (" + kind + ")") + " in " + field;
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

    private final Supplier<Stream<String>> quotes;
    private @Nullable Set<String> supplied;

    /**
     * The policy of a text composed from these results: their cited quotes supply its links.
     */
    public FeedbackTextPolicy(List<AdmittedResultSnapshot> results) {
        this(() -> results.stream()
                .flatMap(row -> Stream.concat(
                        row.candidate().evidence().citations().stream(),
                        row.problems().stream().flatMap(problem -> problem.candidate().citations().stream())))
                .map(EvidenceCitation::quote));
    }

    private FeedbackTextPolicy(Supplier<Stream<String>> quotes) {
        this.quotes = quotes;
    }

    /**
     * The writer may use only these quotes. A link that only another result quotes stays refused.
     */
    public static FeedbackTextPolicy suppliedBy(Collection<String> quotes) {
        var copy = List.copyOf(quotes);
        return new FeedbackTextPolicy(copy::stream);
    }

    /** The first model-written text of the piece that breaks a rule, or null when the piece may be prepared. */
    @Nullable
    public Refusal refusal(ComposedFeedback piece) {
        var texts = new LinkedHashMap<String, String>();
        if (piece.summary() != null) texts.put("summary", piece.summary());
        for (int index = 0; index < piece.notes().size(); index++)
            texts.put("notes[" + index + "]", piece.notes().get(index).body());
        var page = piece.page();
        if (page != null) {
            texts.put("page.title", page.title());
            texts.put("page.body", page.body());
            texts.put("page.nextStep", page.nextStep());
        }
        return refusal(texts);
    }

    /** The first model-written text, by its field such as {@code notes[1]}, that breaks a rule; null when none does. */
    @Nullable
    public Refusal refusal(Map<String, String> textsByField) {
        for (var text : textsByField.entrySet()) {
            var rule = broken(text.getValue());
            if (rule == null) continue;
            String kind = rule == Rule.CREDENTIAL
                    ? credential(text.getValue(), Reading.of(text.getValue()))
                            .map(CredentialForm::label)
                            .orElse(null)
                    : null;
            return new Refusal(rule, text.getKey(), kind, correction(rule, text.getKey(), kind));
        }
        return null;
    }

    private static String correction(Rule rule, String field, @Nullable String kind) {
        String broken = switch (rule) {
            case CREDENTIAL ->
                "repeats a key, token or password" + (kind == null ? "" : " (" + kind + ")")
                        + ". Leave its value out. Name its kind, and write its place in backticks, such as `Config.java:12`";
            case LINK -> "has a link that no cited quote supplies. Write no links: Hephaestus adds its own";
            case MENTION ->
                "has an @-mention or Slack mention. Mention no one, and put code such as `@Override` in backticks";
            case HTML -> "has raw HTML. Put code such as `List<String>` in backticks";
            case IMAGE -> "has an image. Write no images";
            case HIDDEN_CHARACTER -> "has a hidden or direction-changing character. Remove it";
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
        return read.links.isEmpty() || supplied().containsAll(read.links) ? null : Rule.LINK;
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
