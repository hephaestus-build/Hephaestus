package de.tum.cit.aet.hephaestus.practices.guardrail;

import de.tum.cit.aet.hephaestus.evidence.HiddenCharacters;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import org.commonmark.node.AbstractVisitor;
import org.commonmark.node.Code;
import org.commonmark.node.HtmlBlock;
import org.commonmark.node.HtmlInline;
import org.commonmark.node.Image;
import org.commonmark.node.Link;
import org.commonmark.node.Node;
import org.commonmark.node.Text;
import org.commonmark.parser.Parser;
import org.commonmark.renderer.markdown.MarkdownRenderer;

/**
 * The Markdown of a copy on the work, as the guardrails leave it. It keeps text, emphasis, code, lists, task lists, and
 * links to the work's host and to this instance. It drops images, raw HTML, HTML comments, and tag, bidirectional and
 * other hidden characters. A link to another host keeps its text and loses its target. A mention, and a bare address
 * on another host, become code, which neither provider links. Only {@link #addressed} adds a mention.
 *
 * <p>Delivery still writes each copy for its provider ({@code PostedText}).
 */
public final class CopyMarkdown {
    private static final Parser PARSER = Parser.builder().build();
    private static final MarkdownRenderer RENDERER = MarkdownRenderer.builder().build();

    // A GitHub or GitLab user, team or group mention. An e-mail address is not one.
    private static final Pattern MENTION =
            Pattern.compile("(?<![A-Za-z0-9_])@[A-Za-z0-9](?:[A-Za-z0-9_./-]*[A-Za-z0-9_])?");

    // GitHub and GitLab turn a bare web address into a link.
    private static final Pattern BARE_LINK =
            Pattern.compile("(?i)(?<![\\p{L}\\p{N}])(?:https?://|www\\.)[^\\s<>\"'`]+");

    // The renderer escapes the brackets of a task list item, which would make it plain text.
    private static final Pattern ESCAPED_TASK = Pattern.compile("(?m)^(\\s*(?:[-*+]|\\d+[.)]) )\\\\\\[([ xX])\\\\\\]");

    private static final Pattern ESCAPED = Pattern.compile(MENTION.pattern() + "|" + BARE_LINK.pattern());

    private static final Pattern LOGIN = Pattern.compile("[A-Za-z0-9][A-Za-z0-9-]{0,38}");

    private CopyMarkdown() {}

    /** The model's Markdown with everything that the copy may not carry dropped or escaped. */
    public static String sanitize(String markdown, Set<String> linkHosts) {
        var hosts =
                linkHosts.stream().map(host -> host.toLowerCase(Locale.ROOT)).toList();
        Node document = PARSER.parse(HiddenCharacters.strip(markdown));
        var unsafe = new Unsafe(hosts);
        document.accept(unsafe);
        unsafe.apply();
        return ESCAPED_TASK
                .matcher(RENDERER.render(document))
                .replaceAll("$1[$2]")
                .strip();
    }

    /** A sanitized text that the server addresses to a person by their provider login. */
    public static String addressed(String login, String sanitized) {
        if (!LOGIN.matcher(login).matches()) throw new IllegalArgumentException("Not a provider login");
        return "@" + login + " " + sanitized;
    }

    /** Collects the changes first, because a visitor may not unlink the node that it stands on. */
    private static final class Unsafe extends AbstractVisitor {
        private final List<String> hosts;
        private final List<Node> dropped = new ArrayList<>();
        private final List<Link> unlinked = new ArrayList<>();
        private final List<Text> texts = new ArrayList<>();

        Unsafe(List<String> hosts) {
            this.hosts = hosts;
        }

        @Override
        public void visit(Image image) {
            dropped.add(image);
        }

        @Override
        public void visit(HtmlInline html) {
            dropped.add(html);
        }

        @Override
        public void visit(HtmlBlock html) {
            dropped.add(html);
        }

        @Override
        public void visit(Link link) {
            if (!allowed(link.getDestination())) unlinked.add(link);
            visitChildren(link);
        }

        @Override
        public void visit(Text text) {
            texts.add(text);
        }

        void apply() {
            dropped.forEach(Node::unlink);
            for (Link link : unlinked) {
                Node child = link.getFirstChild();
                while (child != null) {
                    Node next = child.getNext();
                    link.insertBefore(child);
                    child = next;
                }
                link.unlink();
            }
            texts.forEach(this::escape);
        }

        /** Splits a text so that each mention and each bare address on another host is a code span. */
        private void escape(Text text) {
            String literal = HiddenCharacters.strip(text.getLiteral());
            var pieces = new ArrayList<Node>();
            int from = 0;
            var matcher = ESCAPED.matcher(literal);
            while (matcher.find()) {
                if (matcher.group().startsWith("@") || !allowed(matcher.group())) {
                    if (matcher.start() > from) pieces.add(new Text(literal.substring(from, matcher.start())));
                    pieces.add(new Code(matcher.group()));
                    from = matcher.end();
                }
            }
            if (pieces.isEmpty()) {
                text.setLiteral(literal);
                return;
            }
            if (from < literal.length()) pieces.add(new Text(literal.substring(from)));
            pieces.forEach(text::insertBefore);
            text.unlink();
        }

        private boolean allowed(String destination) {
            String address = destination.regionMatches(true, 0, "www.", 0, 4) ? "https://" + destination : destination;
            try {
                var uri = new URI(address);
                String scheme = uri.getScheme();
                String host = uri.getHost();
                return scheme != null
                        && host != null
                        && (scheme.equalsIgnoreCase("https") || scheme.equalsIgnoreCase("http"))
                        && hosts.contains(host.toLowerCase(Locale.ROOT));
            } catch (URISyntaxException malformed) {
                return false;
            }
        }
    }
}
