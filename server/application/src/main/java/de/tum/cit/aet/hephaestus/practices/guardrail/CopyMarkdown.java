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
import org.commonmark.node.CustomNode;
import org.commonmark.node.FencedCodeBlock;
import org.commonmark.node.HardLineBreak;
import org.commonmark.node.Heading;
import org.commonmark.node.HtmlBlock;
import org.commonmark.node.HtmlInline;
import org.commonmark.node.Image;
import org.commonmark.node.IndentedCodeBlock;
import org.commonmark.node.Link;
import org.commonmark.node.LinkReferenceDefinition;
import org.commonmark.node.ListItem;
import org.commonmark.node.Node;
import org.commonmark.node.Paragraph;
import org.commonmark.node.SoftLineBreak;
import org.commonmark.node.Text;
import org.commonmark.parser.Parser;
import org.commonmark.renderer.NodeRenderer;
import org.commonmark.renderer.markdown.MarkdownNodeRendererContext;
import org.commonmark.renderer.markdown.MarkdownNodeRendererFactory;
import org.commonmark.renderer.markdown.MarkdownRenderer;

/**
 * The Markdown of a copy on the work, as the guardrails leave it. It keeps text, emphasis, code, lists, task lists, and
 * links to the work's host and to this instance. It drops images, raw HTML, HTML comments, link definitions, and tag,
 * bidirectional and other hidden characters, also in link titles. A link to another host or with another scheme keeps
 * its text and loses its target. Everything else that a provider would make live becomes code, which neither provider
 * links: a mention, an e-mail address, a bare address on another host or with another scheme, a reference to another
 * repository, and a GitLab quick action at the start of a line. Only {@link #addressed} adds a mention.
 *
 * <p>Delivery still writes each copy for its provider ({@code PostedText}).
 */
public final class CopyMarkdown {
    private static final Parser PARSER = Parser.builder().build();
    private static final MarkdownRenderer RENDERER =
            MarkdownRenderer.builder().nodeRendererFactory(new TaskMarkers()).build();

    private static final String NAME = "[A-Za-z0-9_.](?:[A-Za-z0-9_./-]*[A-Za-z0-9_])?";

    // Each alternative is a run that GitHub or GitLab would turn into a link, a notification or a command. A mention
    // takes the whole `@a@b` run: a code span that ends before `@b` would leave `@b` live after it.
    private static final Pattern LIVE = Pattern.compile(String.join(
            "|",
            "[A-Za-z0-9._%+-]+@[A-Za-z0-9-]+(?:\\.[A-Za-z0-9-]+)+",
            "(?<![A-Za-z0-9_])@" + NAME + "(?:@" + NAME + ")*",
            "(?i:(?<![\\p{L}\\p{N}])(?:[a-z][a-z0-9+.-]*://|www\\.)[^\\s<>\"'`]+)",
            "(?<![A-Za-z0-9_])[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+[#!][0-9]+",
            "(?i:(?<![A-Za-z0-9_])GH-[0-9]+)"));

    // A GitLab quick action is a line that starts with `/` and a command name.
    private static final Pattern QUICK_ACTION = Pattern.compile("^/[A-Za-z_]\\S*");

    // A task marker is `[ ]` or `[x]` followed by a space or the end; any other character after `]` could start a link.
    private static final Pattern TASK = Pattern.compile("^\\[([ xX])\\](?=[ \\t]|$)");

    private static final Pattern WHITESPACE = Pattern.compile("\\s+");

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
        return RENDERER.render(document).strip();
    }

    /**
     * What a reader sees of sanitized Markdown: its text and code, without markup, with each run of whitespace as one
     * space. The guardrails find a stored label or statement in it.
     */
    static String visible(String sanitized) {
        var text = new StringBuilder();
        PARSER.parse(sanitized).accept(new AbstractVisitor() {
            @Override
            public void visit(Text node) {
                text.append(node.getLiteral());
            }

            @Override
            public void visit(Code node) {
                text.append(node.getLiteral());
            }

            @Override
            public void visit(FencedCodeBlock node) {
                text.append(' ').append(node.getLiteral()).append(' ');
            }

            @Override
            public void visit(IndentedCodeBlock node) {
                text.append(' ').append(node.getLiteral()).append(' ');
            }

            @Override
            public void visit(SoftLineBreak node) {
                text.append(' ');
            }

            @Override
            public void visit(HardLineBreak node) {
                text.append(' ');
            }

            @Override
            public void visit(Paragraph node) {
                visitChildren(node);
                text.append(' ');
            }

            @Override
            public void visit(Heading node) {
                visitChildren(node);
                text.append(' ');
            }
        });
        return WHITESPACE.matcher(text).replaceAll(" ").strip();
    }

    /** A sanitized text that the server addresses to a person by their provider login. */
    public static String addressed(String login, String sanitized) {
        if (!LOGIN.matcher(login).matches()) throw new IllegalArgumentException("Not a provider login");
        return "@" + login + " " + sanitized;
    }

    /** The `[ ]` or `[x]` that starts a task list item, written as it is: the renderer would escape it as text. */
    private static final class TaskMarker extends CustomNode {
        private final char mark;

        TaskMarker(char mark) {
            this.mark = mark;
        }
    }

    private static final class TaskMarkers implements MarkdownNodeRendererFactory {
        @Override
        public NodeRenderer create(MarkdownNodeRendererContext context) {
            return new NodeRenderer() {
                @Override
                public Set<Class<? extends Node>> getNodeTypes() {
                    return Set.of(TaskMarker.class);
                }

                @Override
                public void render(Node node) {
                    context.getWriter().raw("[" + ((TaskMarker) node).mark + "]");
                }
            };
        }

        @Override
        public Set<Character> getSpecialCharacters() {
            return Set.of();
        }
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
        public void visit(LinkReferenceDefinition definition) {
            dropped.add(definition);
        }

        @Override
        public void visit(Link link) {
            if (allowed(link.getDestination())) {
                String title = link.getTitle();
                if (title != null) link.setTitle(HiddenCharacters.strip(title));
            } else unlinked.add(link);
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

        /** Splits a text so that a task marker stays one, and each run that a provider would make live is code. */
        private void escape(Text text) {
            String literal = HiddenCharacters.strip(text.getLiteral());
            var pieces = new ArrayList<Node>();
            int from = 0;
            var task = TASK.matcher(literal);
            if (startsTaskItem(text) && task.find()) {
                pieces.add(new TaskMarker(task.group(1).charAt(0)));
                from = task.end();
            } else if (startsLine(text)) {
                var action = QUICK_ACTION.matcher(literal);
                if (action.find()) {
                    pieces.add(new Code(action.group()));
                    from = action.end();
                }
            }
            var live = LIVE.matcher(literal).region(from, literal.length());
            while (live.find()) {
                String run = live.group();
                if (!run.contains("@") && allowed(run)) continue;
                if (live.start() > from) pieces.add(new Text(literal.substring(from, live.start())));
                pieces.add(new Code(run));
                from = live.end();
            }
            if (pieces.isEmpty()) {
                text.setLiteral(literal);
                return;
            }
            if (from < literal.length()) pieces.add(new Text(literal.substring(from)));
            pieces.forEach(text::insertBefore);
            text.unlink();
        }

        private static boolean startsLine(Text text) {
            Node previous = text.getPrevious();
            return previous == null
                    ? text.getParent() instanceof Paragraph
                    : previous instanceof SoftLineBreak || previous instanceof HardLineBreak;
        }

        private static boolean startsTaskItem(Text text) {
            Node parent = text.getParent();
            return text.getPrevious() == null
                    && parent instanceof Paragraph
                    && parent.getPrevious() == null
                    && parent.getParent() instanceof ListItem;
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
