package de.tum.cit.aet.hephaestus.context.actions.text;

import de.tum.cit.aet.hephaestus.platform.security.CredentialForm;
import de.tum.cit.aet.hephaestus.platform.security.HiddenCharacters;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import java.util.regex.Matcher;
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
import org.commonmark.node.LinkReferenceDefinition;
import org.commonmark.node.Paragraph;
import org.commonmark.node.SoftLineBreak;
import org.commonmark.node.Text;
import org.commonmark.parser.Parser;
import org.commonmark.renderer.markdown.MarkdownRenderer;
import org.jspecify.annotations.Nullable;

/**
 * The text policy for model-written feedback and actions on every destination. Hephaestus places line notes and adds its own
 * links. A reply can cite work its readers can open. Feedback can cite links in its evidence. Neither can contain a
 * provider mention, a line that GitLab runs as a command, raw HTML, an image or a hidden or bidirectional control
 * character.
 * Nor does a text repeat a key, token or password of a known form that the work holds: a comment, a message and a page
 * live longer than the committed secret. Code spans and code blocks render as text, so they may quote code; Slack
 * syntax, a command and a credential are refused in them too. The comment of a session goes to the provider with
 * these words unchanged.
 */
public final class FeedbackTextPolicy {
    public enum Rule {
        CREDENTIAL("without the credential"),
        HIDDEN_CHARACTER("without the hidden character"),
        MENTION("without the mention"),
        HTML("without raw HTML"),
        IMAGE("without the image"),
        COMMAND("so that no line starts with a slash command"),
        LINK("without the link that the evidence does not supply");

        private final String repair;

        Rule(String repair) {
            this.repair = repair;
        }
    }

    /** The rule that a text broke and the field that holds it, such as {@code notes[1].text}. */
    public record Refusal(Rule rule, String field) {
        /** What the writer does about it. */
        public String repair() {
            return "Rewrite " + field + " " + rule.repair + ".";
        }
    }

    private static final Parser MARKDOWN = Parser.builder().build();

    // Slack user, group, channel and broadcast syntax. No feedback needs to quote it, even in code.
    private static final Pattern SLACK_SYNTAX = Pattern.compile("<[@#!][^<>\\s]*>");

    // A GitHub or GitLab user, team or group mention. An e-mail address is not one.
    private static final Pattern MENTION = Pattern.compile("(?<![A-Za-z0-9_])@[A-Za-z0-9]");

    // GitLab runs such a line of a comment as a quick action of its author, such as `/close` or `/merge`. It reads the
    // text before the Markdown, so the scan does too, and a path such as `/etc/hosts` is not one.
    private static final Pattern COMMAND = Pattern.compile("(?m)^\\s*/[A-Za-z_]+(?=\\s|$)");

    // GitHub and GitLab turn a bare web address into a link, also right after emphasis marks such as `_` or `*`.
    private static final Pattern BARE_LINK =
            Pattern.compile("(?i)(?<![\\p{L}\\p{N}])(?:https?://|ftp://|www\\.)[^\\s<>\"'`\\\\]+");

    private final Supplier<Stream<String>> quotes;
    private @Nullable Set<String> supplied;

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

    /** The first rule broken in field order and the field that broke it. Returns null when every field passes. */
    @Nullable
    public Refusal refusal(Map<String, String> textsByField) {
        for (var text : textsByField.entrySet()) {
            var rule = broken(text.getValue());
            if (rule == null) continue;
            return new Refusal(rule, text.getKey());
        }
        return null;
    }

    /** The first rule that the text breaks, or null when it may be prepared. */
    @Nullable
    Rule broken(String text) {
        var read = Reading.of(text);
        if (credential(text, read).isPresent()) return Rule.CREDENTIAL;
        if (HiddenCharacters.hides(text)) return Rule.HIDDEN_CHARACTER;
        if (SLACK_SYNTAX.matcher(text).find()) return Rule.MENTION;
        if (COMMAND.matcher(text).find()) return Rule.COMMAND;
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

    public static Set<String> links(String text) {
        return Set.copyOf(Reading.of(text).links);
    }

    /** The shared reader has checked these exact addresses, not other pages on the same hosts. */
    public static FeedbackTextPolicy forReply(Set<String> readable) {
        var policy = new FeedbackTextPolicy(Stream::empty);
        policy.supplied = Set.copyOf(readable);
        return policy;
    }

    /** Keep the label, including inline formatting. The caller checks the resulting text again. */
    public static String withoutUnreadableLinks(String text, Set<String> readable) {
        var document = MARKDOWN.parse(text);
        document.accept(new AbstractVisitor() {
            @Override
            public void visit(Link link) {
                visitChildren(link);
                if (readable.contains(link.getDestination())) return;
                while (link.getFirstChild() != null) link.insertBefore(link.getFirstChild());
                link.unlink();
            }

            @Override
            public void visit(LinkReferenceDefinition definition) {
                if (!readable.contains(definition.getDestination())) definition.unlink();
            }

            @Override
            public void visit(Text node) {
                var bare = BARE_LINK.matcher(node.getLiteral());
                node.setLiteral(bare.replaceAll(match -> {
                    var url = trimmed(match.group());
                    return Matcher.quoteReplacement(
                            readable.contains(url)
                                    ? match.group()
                                    : "link unavailable" + match.group().substring(url.length()));
                }));
            }
        });
        return MarkdownRenderer.builder().build().render(document).strip();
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
