package de.tum.cit.aet.hephaestus.practices.guardrail;

import de.tum.cit.aet.hephaestus.evidence.HiddenCharacters;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import org.commonmark.ext.gfm.tables.TableCell;
import org.commonmark.ext.gfm.tables.TablesExtension;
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
 * repository, and a GitLab quick action at the start of a line. A code span takes any mention run that directly follows
 * it, and touching code spans become one. A fence loses its info string, so no provider draws it as a diagram, math or
 * a suggestion. Each run of {@code $} in text is code, so none starts math: GitHub finds math before it reads a
 * backslash escape. Text that a dropped or unlinked node split is joined first, so the escaping sees the run that the
 * reader will. Only {@link #addressed} adds a mention. Sanitizing sanitized Markdown gives it back unchanged.
 *
 * <p>Delivery still writes each copy for its provider ({@code PostedText}).
 */
public final class CopyMarkdown {
    private static final Parser PARSER = Parser.builder().build();
    // Reads a table as GitHub does, which shows no cell past the header row's count.
    private static final Parser READER =
            Parser.builder().extensions(List.of(TablesExtension.create())).build();
    private static final MarkdownRenderer RENDERER =
            MarkdownRenderer.builder().nodeRendererFactory(new Raws()).build();

    private static final String NAME = "[A-Za-z0-9_.](?:[A-Za-z0-9_./-]*[A-Za-z0-9_])?";

    // Each alternative is a run that GitHub or GitLab would turn into a link, a notification or a command. Every run
    // takes the mention run that directly follows it: a code span that ends before `@b` leaves `@b` live after it.
    private static final Pattern LIVE = Pattern.compile("(?:"
            + String.join(
                    "|",
                    "[A-Za-z0-9._%+-]+@[A-Za-z0-9-]+(?:\\.[A-Za-z0-9-]+)+",
                    "(?<![A-Za-z0-9_])@" + NAME,
                    "(?i:(?<![\\p{L}\\p{N}])(?:[a-z][a-z0-9+.-]*://|www\\.)[^\\s<>\"'`]+)",
                    "(?<![A-Za-z0-9_])[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+[#!][0-9]+",
                    "(?i:(?<![A-Za-z0-9_])GH-[0-9]+)")
            + ")(?:@" + NAME + ")*");

    // A GitLab quick action is a line that starts with `/` and a command name.
    private static final Pattern QUICK_ACTION = Pattern.compile("^/[A-Za-z_]\\S*");

    // A task marker is `[ ]` or `[x]` followed by a space or the end; any other character after `]` could start a link.
    private static final Pattern TASK = Pattern.compile("^\\[([ xX])\\](?=[ \\t]|$)");

    private static final Pattern WHITESPACE = Pattern.compile("\\s+");

    // A run of one or two tildes opens or closes strikethrough on GitHub; GitLab takes two.
    private static final Pattern TILDES = Pattern.compile("(?<!~)~{1,2}(?!~)");

    private static final Pattern DOLLARS = Pattern.compile("\\$+");

    // Stands for struck text in the visible text. The parser replaces U+0000 in its input, so no literal holds it.
    private static final char STRUCK = '\u0000';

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
     * space. Struck text is not seen: a line break stands in its place, so no label spans it. The guardrails find a
     * stored label or statement in it.
     */
    static String visible(String sanitized) {
        var visible = new Visible();
        READER.parse(sanitized).accept(visible);
        visible.endBlock();
        return WHITESPACE.matcher(visible.text).replaceAll(" ").strip().replace(STRUCK, '\n');
    }

    /** A sanitized text that the server addresses to a person by their provider login. */
    public static String addressed(String login, String sanitized) {
        if (!LOGIN.matcher(login).matches()) throw new IllegalArgumentException("Not a provider login");
        return "@" + login + " " + sanitized;
    }

    /** Collects the text of each paragraph, heading or table cell, then leaves out what strikethrough strikes. */
    private static final class Visible extends AbstractVisitor {
        private final StringBuilder text = new StringBuilder();
        private final StringBuilder block = new StringBuilder();
        // The positions in the block that hold code, where a tilde strikes nothing.
        private final BitSet code = new BitSet();

        @Override
        public void visit(Text node) {
            block.append(node.getLiteral());
        }

        @Override
        public void visit(Code node) {
            code.set(block.length(), block.length() + node.getLiteral().length());
            block.append(node.getLiteral());
        }

        @Override
        public void visit(SoftLineBreak node) {
            block.append(' ');
        }

        @Override
        public void visit(HardLineBreak node) {
            block.append(' ');
        }

        @Override
        public void visit(CustomNode node) {
            visitChildren(node);
            if (node instanceof TableCell) endBlock();
        }

        @Override
        public void visit(Paragraph node) {
            visitChildren(node);
            endBlock();
        }

        @Override
        public void visit(Heading node) {
            visitChildren(node);
            endBlock();
        }

        @Override
        public void visit(FencedCodeBlock node) {
            text.append(' ').append(node.getLiteral()).append(' ');
        }

        @Override
        public void visit(IndentedCodeBlock node) {
            text.append(' ').append(node.getLiteral()).append(' ');
        }

        /**
         * Strikes as GitHub does: a tilde run opens when it is left-flanking and closes when it is right-flanking. A
         * closer takes the nearest open run and strikes only when the two have the same length.
         */
        private void endBlock() {
            var struck = new BitSet();
            var openers = new ArrayList<int[]>();
            var tildes = TILDES.matcher(block);
            while (tildes.find()) {
                int start = tildes.start();
                int end = tildes.end();
                if (code.get(start)) continue;
                boolean spaceBefore = space(start - 1);
                boolean spaceAfter = space(end);
                boolean punctuationBefore = punctuation(start - 1);
                boolean punctuationAfter = punctuation(end);
                boolean opens = !spaceAfter && (!punctuationAfter || spaceBefore || punctuationBefore);
                boolean closes = !spaceBefore && (!punctuationBefore || spaceAfter || punctuationAfter);
                if (closes && !openers.isEmpty()) {
                    int[] opener = openers.removeLast();
                    if (opener[1] - opener[0] == end - start) struck.set(opener[0], end);
                } else if (opens) openers.add(new int[] {start, end});
            }
            int from = 0;
            for (int at = struck.nextSetBit(0); at >= 0; at = struck.nextSetBit(from)) {
                text.append(block, from, at).append(' ').append(STRUCK).append(' ');
                from = struck.nextClearBit(at);
            }
            text.append(block, from, block.length()).append(' ');
            block.setLength(0);
            code.clear();
        }

        /** The block's edges count as whitespace. */
        private boolean space(int at) {
            return at < 0 || at >= block.length() || Character.isWhitespace(block.charAt(at));
        }

        /** Code counts as punctuation, because a backtick stands next to the tilde in the Markdown. */
        private boolean punctuation(int at) {
            if (space(at)) return false;
            if (code.get(at)) return true;
            return switch (Character.getType(block.charAt(at))) {
                case Character.CONNECTOR_PUNCTUATION,
                        Character.DASH_PUNCTUATION,
                        Character.START_PUNCTUATION,
                        Character.END_PUNCTUATION,
                        Character.INITIAL_QUOTE_PUNCTUATION,
                        Character.FINAL_QUOTE_PUNCTUATION,
                        Character.OTHER_PUNCTUATION,
                        Character.MATH_SYMBOL,
                        Character.CURRENCY_SYMBOL,
                        Character.MODIFIER_SYMBOL,
                        Character.OTHER_SYMBOL -> true;
                default -> false;
            };
        }
    }

    /** Markdown written as it is, because the renderer would escape it as text: a task list item's `[ ]` or `[x]`. */
    private static final class Raw extends CustomNode {
        private final String markdown;

        Raw(String markdown) {
            this.markdown = markdown;
        }
    }

    private static final class Raws implements MarkdownNodeRendererFactory {
        @Override
        public NodeRenderer create(MarkdownNodeRendererContext context) {
            return new NodeRenderer() {
                @Override
                public Set<Class<? extends Node>> getNodeTypes() {
                    return Set.of(Raw.class);
                }

                @Override
                public void render(Node node) {
                    context.getWriter().raw(((Raw) node).markdown);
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

        @Override
        public void visit(FencedCodeBlock fence) {
            fence.setInfo("");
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
            for (Text text : texts) join(text);
            for (Text text : texts) if (text.getParent() != null) escape(text);
        }

        /** Takes the texts that follow this one, which a dropped or unlinked node split from it, into it. */
        private static void join(Text text) {
            if (text.getParent() == null) return;
            while (text.getNext() instanceof Text next) {
                text.setLiteral(text.getLiteral() + next.getLiteral());
                next.unlink();
            }
        }

        /**
         * Splits a text so that a task marker stays one, and each run of `$` and each run that a provider would make
         * live is code. A code span at either end joins the code span next to it: two touching spans would render as
         * one garbled span.
         */
        private void escape(Text text) {
            String literal = HiddenCharacters.strip(text.getLiteral());
            var pieces = new ArrayList<Node>();
            int from = 0;
            var task = TASK.matcher(literal);
            if (startsTaskItem(text) && task.find()) {
                pieces.add(new Raw("[" + task.group(1) + "]"));
                from = task.end();
            } else if (startsLine(text)) {
                var action = QUICK_ACTION.matcher(literal);
                if (action.find()) {
                    code(pieces, action.group());
                    from = action.end();
                }
            }
            var live = LIVE.matcher(literal).region(from, literal.length());
            while (live.find()) {
                String run = live.group();
                if (!run.contains("@") && allowed(run)) continue;
                if (live.start() > from) text(pieces, literal.substring(from, live.start()));
                code(pieces, run);
                from = live.end();
            }
            if (from < literal.length()) text(pieces, literal.substring(from));
            if (pieces.isEmpty() || (pieces.size() == 1 && pieces.getFirst() instanceof Text)) {
                text.setLiteral(literal);
                return;
            }
            if (pieces.getFirst() instanceof Code first && text.getPrevious() instanceof Code before) {
                before.setLiteral(before.getLiteral() + first.getLiteral());
                pieces.removeFirst();
            }
            Node last = pieces.isEmpty() ? text.getPrevious() : pieces.getLast();
            if (last instanceof Code code && text.getNext() instanceof Code after) {
                code.setLiteral(code.getLiteral() + after.getLiteral());
                after.unlink();
            }
            pieces.forEach(text::insertBefore);
            text.unlink();
        }

        /** Adds the text, with each run of `$` as code. */
        private static void text(List<Node> pieces, String literal) {
            int from = 0;
            var dollars = DOLLARS.matcher(literal);
            while (dollars.find()) {
                if (dollars.start() > from) pieces.add(new Text(literal.substring(from, dollars.start())));
                code(pieces, dollars.group());
                from = dollars.end();
            }
            if (from < literal.length()) pieces.add(new Text(literal.substring(from)));
        }

        /** Adds the code, joined to a code piece that it touches. */
        private static void code(List<Node> pieces, String literal) {
            if (!pieces.isEmpty() && pieces.getLast() instanceof Code before)
                before.setLiteral(before.getLiteral() + literal);
            else pieces.add(new Code(literal));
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
