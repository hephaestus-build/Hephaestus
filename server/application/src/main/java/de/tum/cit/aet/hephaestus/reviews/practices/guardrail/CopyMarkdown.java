package de.tum.cit.aet.hephaestus.reviews.practices.guardrail;

import de.tum.cit.aet.hephaestus.work.evidence.HiddenCharacters;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import org.commonmark.ext.gfm.tables.TableBlock;
import org.commonmark.ext.gfm.tables.TableCell;
import org.commonmark.ext.gfm.tables.TableHead;
import org.commonmark.ext.gfm.tables.TableRow;
import org.commonmark.ext.gfm.tables.TablesExtension;
import org.commonmark.node.AbstractVisitor;
import org.commonmark.node.Code;
import org.commonmark.node.CustomBlock;
import org.commonmark.node.CustomNode;
import org.commonmark.node.Emphasis;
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
import org.commonmark.node.SourceSpan;
import org.commonmark.node.StrongEmphasis;
import org.commonmark.node.Text;
import org.commonmark.parser.IncludeSourceSpans;
import org.commonmark.parser.Parser;
import org.commonmark.renderer.NodeRenderer;
import org.commonmark.renderer.markdown.MarkdownNodeRendererContext;
import org.commonmark.renderer.markdown.MarkdownNodeRendererFactory;
import org.commonmark.renderer.markdown.MarkdownRenderer;
import org.jspecify.annotations.Nullable;

/**
 * The Markdown of a copy on the work, as the guardrails leave it. It keeps text, emphasis, code, lists, task lists, and
 * links to the work's host and to this instance. It drops images, raw HTML, HTML comments, link definitions, and tag,
 * bidirectional and other hidden characters, also in link titles. A link to another host or with another scheme keeps
 * its text and loses its target. Everything else that a provider would make live becomes code, which neither provider
 * links: a mention, an e-mail address, a bare address on another host or with another scheme, a reference to another
 * repository, and a GitLab quick action at the start of a line. A code span takes any mention run that directly follows
 * it, and touching code spans become one. A fence loses its info string, so no provider draws it as a diagram, math or
 * a suggestion, and an indented code block is written fenced, so no layer that strips or flattens lines makes it text.
 * A drop leaves no blank line, line break or empty emphasis behind. Each run of {@code $} in text is code, so none starts math: GitHub finds math before it reads a
 * backslash escape. Text that a dropped, unlinked or emptied node split is joined first, so the escaping sees the run that the
 * reader will. Only {@link #addressed} adds a mention. The pass repeats until its output settles, so sanitizing sanitized Markdown gives it back unchanged.
 *
 * <p>Delivery still writes each copy for its provider ({@code PostedText}).
 */
public final class CopyMarkdown {
    private static final Parser PARSER = Parser.builder().build();
    // Reads a table as GitHub does, which shows no cell past the header row's count. The sanitizer leaves no table
    // that this parser builds and GitHub does not.
    private static final Parser READER =
            Parser.builder().extensions(List.of(TablesExtension.create())).build();
    // Reads a stored label or statement inline only: a line that starts like a heading, list or quote keeps its marker.
    private static final Parser STORED =
            Parser.builder().enabledBlockTypes(Set.of()).build();
    private static final Parser TABLES = Parser.builder()
            .extensions(List.of(TablesExtension.create()))
            .includeSourceSpans(IncludeSourceSpans.BLOCKS)
            .build();
    private static final MarkdownRenderer RENDERER =
            MarkdownRenderer.builder().nodeRendererFactory(new Raws()).build();

    private static final String NAME = "[A-Za-z0-9_.](?:[A-Za-z0-9_./-]*[A-Za-z0-9_])?";

    // Each alternative is a run that GitHub or GitLab would turn into a link, a notification or a command. Each one
    // follows a provider's rule and, where it cannot follow it exactly, takes more: code costs a link, a live run costs
    // trust. The rules are cmark-gfm's `extensions/autolink.c` (GitHub) and comrak's `autolink.rs` (GitLab), and the
    // providers' reference filters, which read Ruby's ASCII-only `\w`. Every run takes the mention run that directly
    // follows it: a code span that ends before `@b` leaves `@b` live after it.
    private static final Pattern LIVE = Pattern.compile("(?:"
            + String.join(
                    "|",
                    // An e-mail address. Both renderers step back from the `@` over ASCII letters, digits and `.+-_`,
                    // and read a domain of ASCII letters, digits, `-`, `_` and dots, with a dot before a letter or
                    // digit. The domain may start with a dot.
                    "[A-Za-z0-9._%+-]+@[A-Za-z0-9_.-]*\\.[A-Za-z0-9](?:[A-Za-z0-9_.-]*[A-Za-z0-9])?",
                    // A user or team mention, after no ASCII word character, so `鍵@carol` is live.
                    "(?<![A-Za-z0-9_])@" + NAME,
                    // An address with a scheme. Both renderers step back only over ASCII letters to find the scheme, so
                    // a scheme after a digit, `é` or `鍵` is live, and a letter before it joins this run. They end the
                    // address only at a blank or `<`, so quotes and backticks belong to it.
                    "(?i:(?<![a-z])[a-z][a-z0-9+.-]*://[^\\s<]+)",
                    // An address that starts with `www.`. The renderers link it only after a blank or `*_~(`; this
                    // takes it after anything but a letter or digit.
                    "(?i:(?<![\\p{L}\\p{N}])www\\.[^\\s<]+)",
                    // A reference to another repository: GitHub's `owner/repo#n`, GitLab's `group/project#n` or `!n`.
                    "(?<![A-Za-z0-9_])[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+[#!][0-9]+",
                    // GitHub's `GH-n`.
                    "(?i:(?<![A-Za-z0-9_])GH-[0-9]+)")
            + ")(?:@" + NAME + ")*");

    // A GitLab quick action is a source line whose first character is `/`, followed by a command name. This takes any
    // name, in either case.
    private static final Pattern QUICK_ACTION = Pattern.compile("^/[A-Za-z_]\\S*");

    // A task marker is `[ ]` or `[x]` followed by a space or the end; any other character after `]` could start a link.
    private static final Pattern TASK = Pattern.compile("^\\[([ xX])\\](?=[ \\t]|$)");

    private static final Pattern WHITESPACE = Pattern.compile("\\s+");

    private static final Pattern TILDES = Pattern.compile("~+");

    // A line that starts with three tildes opens a code fence, and the renderer does not escape it.
    private static final Pattern FENCE = Pattern.compile("^~{3}");

    // A line that starts with a plus and a blank is a list item, and the renderer does not escape the plus. A plus
    // right before a code span starts none.
    private static final Pattern PLUS = Pattern.compile("^\\+(?=[ \\t]|$)");

    // Markdown strips only spaces and tabs at a line's edges. A wide blank such as U+3000 is text.
    private static final Pattern LEADING_BLANKS = Pattern.compile("^[ \\t]+");
    private static final Pattern TRAILING_BLANKS = Pattern.compile("[ \\t]+$");

    private static final Pattern DOLLARS = Pattern.compile("\\$+");

    private static final Pattern LOGIN = Pattern.compile("[A-Za-z0-9][A-Za-z0-9-]{0,38}");

    private CopyMarkdown() {}

    /** The passes that {@link #sanitize} makes at most before it gives up. */
    static final int PASSES = 8;

    /**
     * The model's Markdown with everything that the copy may not carry dropped or escaped, or empty when it does not
     * settle. A pass reads its input as the provider reads it, but its output can read differently again: a drop can
     * end the emphasis that kept an address apart from the text after it. So the passes repeat until one gives back its
     * input, and that output has nothing left that a pass would escape.
     */
    public static Optional<String> sanitize(String markdown, Set<String> linkHosts) {
        return sanitize(markdown, linkHosts, PASSES);
    }

    static Optional<String> sanitize(String markdown, Set<String> linkHosts, int passes) {
        var hosts =
                linkHosts.stream().map(host -> host.toLowerCase(Locale.ROOT)).toList();
        String out = pass(markdown, hosts);
        for (int pass = 1; pass < passes; pass++) {
            String again = pass(out, hosts);
            if (again.equals(out)) return Optional.of(out);
            out = again;
        }
        return Optional.empty();
    }

    private static String pass(String markdown, List<String> hosts) {
        Node document = PARSER.parse(HiddenCharacters.strip(markdown));
        var unsafe = new Unsafe(hosts);
        document.accept(unsafe);
        unsafe.apply();
        return untabled(RENDERER.render(document).stripTrailing());
    }

    /**
     * The Markdown with no table whose header row and delimiter row differ in their cell count. GitHub builds no such
     * table and reads its lines as one paragraph. {@link #READER} builds one when the header has fewer cells. An escaped
     * first pipe of the delimiter row makes both read the paragraph. That row can then head a new table, so this repeats
     * until no table changes; each pass escapes at least one line.
     */
    private static String untabled(String markdown) {
        String out = markdown;
        for (long pass = out.lines().count(); pass > 0; pass--) {
            String escaped = escapeMismatchedTables(out);
            if (escaped.equals(out)) return out;
            out = escaped;
        }
        return out;
    }

    private static String escapeMismatchedTables(String markdown) {
        var escapes = new ArrayList<Integer>();
        TABLES.parse(markdown).accept(new AbstractVisitor() {
            @Override
            public void visit(CustomBlock block) {
                List<SourceSpan> lines = block.getSourceSpans();
                if (block instanceof TableBlock && lines.size() >= 2) {
                    SourceSpan line = lines.get(1);
                    String delimiter =
                            markdown.substring(line.getInputIndex(), line.getInputIndex() + line.getLength());
                    if (headerCells(block) != columns(delimiter)) {
                        // The parser builds no table whose delimiter row has no pipe.
                        escapes.add(line.getInputIndex() + delimiter.indexOf('|'));
                    }
                }
                visitChildren(block);
            }
        });
        var out = new StringBuilder(markdown);
        // From the end, so that each backslash leaves the positions before it in place.
        escapes.sort(Comparator.reverseOrder());
        for (int at : escapes) out.insert(at, '\\');
        return out.toString();
    }

    /** The cells of the header row as the parser split it, which is how GitHub splits it. */
    private static int headerCells(Node table) {
        if (!(table.getFirstChild() instanceof TableHead head) || !(head.getFirstChild() instanceof TableRow row))
            return -1;
        int cells = 0;
        for (Node cell = row.getFirstChild(); cell != null; cell = cell.getNext()) cells++;
        return cells;
    }

    /**
     * The columns of a delimiter row, which holds only pipes, dashes, colons and whitespace: its pipes split it, and a
     * leading or trailing pipe opens no column.
     */
    private static int columns(String delimiter) {
        String line = delimiter.strip();
        int pipes = (int) line.chars().filter(character -> character == '|').count();
        return pipes + 1 - (line.startsWith("|") ? 1 : 0) - (line.length() > 1 && line.endsWith("|") ? 1 : 0);
    }

    /**
     * What a reader sees of sanitized Markdown: its text and code, without markup, with each run of whitespace as one
     * space, and the characters of it that strikethrough may strike. The guardrails find a stored label or statement
     * in this text, and count it only where none of its characters may be struck.
     */
    static Shown visible(String sanitized) {
        return shown(READER.parse(sanitized));
    }

    /**
     * A stored label or statement as a reader sees it when the copy shows it as text: its inline text, with its tildes
     * and every word between them, since what may be struck is a property of the copy.
     */
    static String stored(String text) {
        return shown(STORED.parse(HiddenCharacters.strip(text))).text();
    }

    private static Shown shown(Node document) {
        var visible = new Visible();
        document.accept(visible);
        visible.endBlock();
        String all = visible.text.toString();
        String raw = all.strip();
        int lead = all.length() - all.stripLeading().length();
        var text = new StringBuilder();
        var struck = new BitSet();
        var blanks = WHITESPACE.matcher(raw);
        for (int at = 0; at < raw.length(); ) {
            boolean blank = blanks.region(at, raw.length()).lookingAt();
            int end = blank ? blanks.end() : at + 1;
            if (any(visible.struck, lead + at, lead + end)) struck.set(text.length());
            text.append(blank ? ' ' : raw.charAt(at));
            at = end;
        }
        return new Shown(text.toString(), struck);
    }

    /** A visible text, and the characters of it that strikethrough may strike. */
    record Shown(String text, BitSet struck) {
        /** Whether strikethrough may strike a character of {@code text} from {@code from} up to {@code to}. */
        boolean strikes(int from, int to) {
            return any(struck, from, to);
        }
    }

    private static boolean any(BitSet bits, int from, int to) {
        int at = bits.nextSetBit(from);
        return at >= 0 && at < to;
    }

    /** A sanitized text that the server addresses to a person by their provider login. */
    public static String addressed(String login, String sanitized) {
        if (!LOGIN.matcher(login).matches()) throw new IllegalArgumentException("Not a provider login");
        return "@" + login + " " + sanitized;
    }

    /**
     * Collects the text of each paragraph, heading or table cell, then marks what strikethrough may strike. GitHub
     * strikes only between two tilde runs of one length in one block, so the text from the first run of a length to the
     * last one holds all that it strikes. This strikes more than GitHub does, on purpose: a copy that it refuses is
     * written again, and emulating GitHub's pairing missed struck text.
     */
    private static final class Visible extends AbstractVisitor {
        private final StringBuilder text = new StringBuilder();
        private final BitSet struck = new BitSet();
        private final StringBuilder block = new StringBuilder();
        // The tilde runs of the block, outside code, as {start, end}. A run never spans two text nodes.
        private final List<int[]> runs = new ArrayList<>();

        @Override
        public void visit(Text node) {
            // A stored text's entity can decode to a hidden character, which the sanitizer strips from the copy.
            String literal = HiddenCharacters.strip(node.getLiteral());
            var tildes = TILDES.matcher(literal);
            while (tildes.find()) runs.add(new int[] {block.length() + tildes.start(), block.length() + tildes.end()});
            block.append(literal);
        }

        @Override
        public void visit(Code node) {
            block.append(node.getLiteral());
        }

        // Only a stored text still holds an image. The copy drops it, so its alt text never shows.
        @Override
        public void visit(Image node) {}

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
         * A run of one tilde or of two counts for its length. A longer run counts for both, because the run that
         * GitHub reads can be shorter: the renderer writes a line's first tilde escaped.
         */
        private void endBlock() {
            int base = text.length();
            for (int length = 1; length <= 2; length++) {
                int first = -1;
                int last = -1;
                for (int[] run : runs) {
                    int runLength = run[1] - run[0];
                    if (runLength != length && runLength <= 2) continue;
                    if (first < 0) first = run[0];
                    else last = run[1];
                }
                if (last >= 0) struck.set(base + first, base + last);
            }
            text.append(block).append(' ');
            block.setLength(0);
            runs.clear();
        }
    }

    /**
     * Markdown written as it is: a task list item's `[ ]` or `[x]`, which the renderer would escape, and the escaped
     * first tilde of a line, which it would not.
     */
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
        private final List<IndentedCodeBlock> indented = new ArrayList<>();
        // Each paragraph, heading, emphasis and link, inner ones first, to trim and to remove when left empty.
        private final List<Node> containers = new ArrayList<>();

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
            containers.add(link);
        }

        @Override
        public void visit(Paragraph paragraph) {
            visitChildren(paragraph);
            containers.add(paragraph);
        }

        @Override
        public void visit(Heading heading) {
            visitChildren(heading);
            containers.add(heading);
        }

        @Override
        public void visit(Emphasis emphasis) {
            visitChildren(emphasis);
            containers.add(emphasis);
        }

        @Override
        public void visit(StrongEmphasis emphasis) {
            visitChildren(emphasis);
            containers.add(emphasis);
        }

        @Override
        public void visit(Text text) {
            texts.add(text);
        }

        @Override
        public void visit(FencedCodeBlock fence) {
            fence.setInfo("");
        }

        @Override
        public void visit(IndentedCodeBlock code) {
            indented.add(code);
        }

        /**
         * Writes each indented code block as a fenced one. An indent is code only while every layer keeps the line's
         * leading blanks, and a layer that strips or flattens lines would make it live text. The renderer makes the
         * fence longer than any backtick run in the code.
         */
        void apply() {
            for (IndentedCodeBlock code : indented) {
                var fence = new FencedCodeBlock();
                fence.setLiteral(code.getLiteral());
                code.insertBefore(fence);
                code.unlink();
            }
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
            for (Text text : texts) text.setLiteral(HiddenCharacters.strip(text.getLiteral()));
            for (Node container : containers) {
                if (container.getParent() == null) continue;
                trim(container);
                if (container.getFirstChild() == null && !(container instanceof Heading)) container.unlink();
            }
            for (Text text : texts) if (text.getParent() != null) escape(text);
        }

        /**
         * Leaves no line break at either end of a container, no blank at either end of a paragraph, heading or
         * emphasis, no two breaks in a row and no two touching code spans. A drop, a stripped hidden character or a
         * backslash at the end of a paragraph's first line leaves one, and the renderer's output for it reads
         * differently a second time.
         */
        private static void trim(Node container) {
            // A link has no flanking rule, so a blank at its edge may be all that keeps two words apart. Emphasis
            // flanking counts every Unicode blank.
            boolean edges = !(container instanceof Link);
            boolean emphasis = container instanceof Emphasis || container instanceof StrongEmphasis;
            // A removed node leaves the texts around it as neighbours, which the reader sees as one run. Every
            // parent of a text is a container, trimmed after its children.
            for (Node child = container.getFirstChild(); child != null; child = child.getNext())
                if (child instanceof Text text) join(text);
            for (Node child = container.getFirstChild(); child != null; ) {
                Node next = child.getNext();
                if (child instanceof Text text) {
                    String literal = text.getLiteral();
                    if (lineBreak(child.getPrevious()))
                        literal = LEADING_BLANKS.matcher(literal).replaceFirst("");
                    else if (edges && child.getPrevious() == null)
                        literal = emphasis
                                ? literal.stripLeading()
                                : LEADING_BLANKS.matcher(literal).replaceFirst("");
                    if (lineBreak(next))
                        literal = TRAILING_BLANKS.matcher(literal).replaceFirst("");
                    else if (edges && next == null)
                        literal = emphasis
                                ? literal.stripTrailing()
                                : TRAILING_BLANKS.matcher(literal).replaceFirst("");
                    if (literal.isEmpty()) text.unlink();
                    else text.setLiteral(literal);
                }
                child = next;
            }
            for (Node child = container.getFirstChild(); child != null; ) {
                Node next = child.getNext();
                if (lineBreak(child) && (child.getPrevious() == null || next == null || lineBreak(next)))
                    child.unlink();
                else if (child instanceof Code code && next instanceof Code after) {
                    code.setLiteral(code.getLiteral() + after.getLiteral());
                    after.unlink();
                    continue;
                }
                child = next;
            }
        }

        /**
         * The address without the punctuation that cmark-gfm's {@code autolink_delim} leaves out of the link. It keeps a
         * closing parenthesis that one in the address opens, which changes no host, so this drops each. It also leaves
         * out `*`, `_` and an entity, but the renderer escapes those, and GitHub then links the backslash with the
         * address. So they stay in, and the address with them is no allowed one.
         */
        private static String linked(String run) {
            int end = run.length();
            while (end > 0 && "?!.,:~'\")".indexOf(run.charAt(end - 1)) >= 0) end--;
            return run.substring(0, end);
        }

        /**
         * Whether a blank, a line end or the end of the block comes after the text. The renderers read an address up to a
         * blank, so the code span, emphasis or link that follows would extend it to another host.
         */
        private static boolean blankFollows(Node text) {
            Node node = text;
            while (node.getNext() == null
                    && (node.getParent() instanceof Emphasis || node.getParent() instanceof StrongEmphasis))
                node = node.getParent();
            Node next = node.getNext();
            return next == null
                    || lineBreak(next)
                    || (next instanceof Text after
                            && (after.getLiteral().startsWith(" ")
                                    || after.getLiteral().startsWith("\t")));
        }

        private static boolean lineBreak(@Nullable Node node) {
            return node instanceof SoftLineBreak || node instanceof HardLineBreak;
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
            lineEnd(text);
            String literal = text.getLiteral();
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
                } else if (FENCE.matcher(literal).find()) {
                    pieces.add(new Raw("\\~"));
                    from = 1;
                } else if (PLUS.matcher(literal).find()
                        && (literal.length() > 1 || !(text.getNext() instanceof Code))) {
                    pieces.add(new Raw("\\+"));
                    from = 1;
                }
            }
            var live = LIVE.matcher(literal).region(from, literal.length());
            while (live.find()) {
                String run = live.group();
                // A `$` becomes code and ends the link there, so the text after it would read as a new run.
                if (!run.contains("@")
                        && !run.contains("$")
                        && allowed(linked(run))
                        && (live.end() < literal.length() || blankFollows(text))) continue;
                if (live.start() > from) text(pieces, literal.substring(from, live.start()));
                code(pieces, run);
                from = live.end();
                // The provider reads the text after a code span as a new text, so a run may start right after it.
                live.region(from, literal.length());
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

        /**
         * Makes the hard break after a pipe that ends its line soft; {@link #trim} already removed the blanks after it.
         * Both parsers then read the same table row: commonmark-java counts a blank cell after such a pipe when the row
         * has no leading pipe, and GitHub does not. GitHub shows a soft break in a comment as a line break too.
         */
        private static void lineEnd(Text text) {
            Node after = text.getNext();
            if (after instanceof HardLineBreak && text.getLiteral().endsWith("|")) {
                after.insertBefore(new SoftLineBreak());
                after.unlink();
            }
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
