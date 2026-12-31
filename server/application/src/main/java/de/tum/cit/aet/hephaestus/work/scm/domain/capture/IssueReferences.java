package de.tum.cit.aet.hephaestus.work.scm.domain.capture;

import de.tum.cit.aet.hephaestus.work.evidence.UnreadIssue;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryMonitorQuery;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import org.commonmark.node.AbstractVisitor;
import org.commonmark.node.Link;
import org.commonmark.node.LinkReferenceDefinition;
import org.commonmark.node.Node;
import org.commonmark.node.Text;
import org.commonmark.parser.IncludeSourceSpans;
import org.commonmark.parser.Parser;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.node.ObjectNode;

/** Parses the work itself. Only numbers in the work's repository ever reach the issue lookup. */
final class IssueReferences {
    private static final int LIMIT = 20;
    private static final Parser MARKDOWN = Parser.builder()
            .includeSourceSpans(IncludeSourceSpans.BLOCKS_AND_INLINES)
            .build();
    private static final Pattern NUMBER_REF = Pattern.compile("(?<![\\w/.-])#(\\d{1,10})(?![\\w]|\\.[0-9])");
    private static final Pattern BRANCH_REF = Pattern.compile("(?:^|/)(\\d{1,7})-");
    private static final Pattern HTML_COMMENT = Pattern.compile("<!--.*?-->", Pattern.DOTALL);
    private static final Pattern HOST = Pattern.compile("(?i)^https?://([^/\\s?#]+?)/");
    private static final String PATH = "[\\w.-]++(?:/[\\w.-]++){1,31}";
    private static final Pattern LINK =
            Pattern.compile("(?i)(?<![\\w/.-])(?<closing>(?:close[sd]?|fix(?:e[sd])?|resolve[sd]?)\\b\\s*+:?\\s*+)?"
                    + "(?<token>(?:https?://(?<host>[^/\\s?#]+)/(?<path>" + PATH + ")/(?:-/)?(?:issues|work_items)/"
                    + "|(?<short>" + PATH + ")#)(?<number>\\d{1,10}))(?![\\w-]|\\.\\d)");

    private record Reference(String path, String reference, boolean closing) {}

    private final List<IssueMentions.Occurrence> occurrences = new ArrayList<>();
    private final Set<Integer> numbers = new LinkedHashSet<>();
    private final Map<String, Reference> links = new LinkedHashMap<>();
    private final String own;
    private final String host;

    IssueReferences(ScmCapturedWork work) {
        own = work.repositoryPath();
        var url = work.url();
        var match = HOST.matcher(url == null ? "" : url);
        host = match.find() ? match.group(1) : "";
    }

    Set<Integer> numbers() {
        return numbers;
    }

    void branch(@Nullable String branch) {
        if (branch == null) return;
        var match = BRANCH_REF.matcher(branch);
        while (match.find()) {
            add("source_branch", match.start(1), match.end(), Long.parseLong(match.group(1)), true);
        }
    }

    void collect(@Nullable String field, @Nullable String text) {
        if (text == null) return;
        // A leading HTML comment can hide a whole CommonMark block. Nonbreaking spaces preserve UTF-16
        // offsets without turning the following prose into indented code.
        var visible = HTML_COMMENT
                .matcher(text)
                .replaceAll(match -> "\u00a0".repeat(match.group().length()))
                .replace("<!--", "\u00a0".repeat(4));
        var number = NUMBER_REF.matcher(visible);
        while (number.find()) {
            add(field, number.start(), number.end(), Long.parseLong(number.group(1)), true);
        }
        if (!visible.contains("/")) return;
        var document = MARKDOWN.parse(visible);
        var destinations = new LinkedHashSet<String>();
        document.accept(new AbstractVisitor() {
            @Override
            public void visit(Link link) {
                destinations.add(link.getDestination());
                visitChildren(link);
            }
        });
        document.accept(new AbstractVisitor() {
            @Override
            public void visit(Text words) {
                for (var span : words.getSourceSpans()) {
                    int start = span.getInputIndex();
                    collectLinks(field, visible, start, start + span.getLength());
                }
            }

            @Override
            public void visit(Link link) {
                visitChildren(link);
                destination(link, link.getDestination(), "](");
            }

            @Override
            public void visit(LinkReferenceDefinition definition) {
                if (destinations.contains(definition.getDestination())) {
                    destination(definition, definition.getDestination(), "]:");
                }
            }

            private void destination(Node node, String url, String separator) {
                // CommonMark decodes entities in a query. Only the issue address must appear verbatim.
                var address = LINK.matcher(url);
                if (!address.lookingAt() || address.group("host") == null) return;
                var spans = node.getSourceSpans();
                if (spans.isEmpty()) return;
                int start = spans.getFirst().getInputIndex();
                var last = spans.getLast();
                String source = visible.substring(start, last.getInputIndex() + last.getLength());
                // An autolink is already present in its text. A destination can start on the next line.
                int offset = source.indexOf(separator);
                if (offset < 0) return;
                int at = source.indexOf(address.group(), offset + separator.length());
                if (at >= 0) collectLinks(field, visible, start + at, start + at + address.end());
            }
        });
    }

    private void add(@Nullable String field, int start, int end, long number, boolean local) {
        if (number <= 0 || number > Integer.MAX_VALUE) return;
        if (local) numbers.add((int) number);
        if (field != null) occurrences.add(new IssueMentions.Occurrence(field, start, end, (int) number, local));
    }

    private void collectLinks(@Nullable String field, String text, int start, int end) {
        var match = LINK.matcher(text).region(start, end);
        while (match.find()) {
            long number = Long.parseLong(match.group("number"));
            if (number == 0 || number > Integer.MAX_VALUE) continue;
            String path = match.group("short");
            boolean sameHost = true;
            if (match.group("host") != null) {
                sameHost = host.equalsIgnoreCase(match.group("host"));
                path = match.group("path");
                if (path != null && path.endsWith("/-")) path = path.substring(0, path.length() - 2);
            }
            if (path == null || path.startsWith("./") || path.startsWith("../")) continue;
            boolean local = sameHost && own.equalsIgnoreCase(path);
            add(field, match.start("token"), match.end(), number, local);
            if (local || !sameHost || !path.contains("/") || path.length() > 255) continue;
            String reference = path + "#" + number;
            links.merge(
                    reference.toLowerCase(Locale.ROOT),
                    new Reference(path, reference, match.group("closing") != null),
                    (first, next) -> first.closing() ? first : next);
        }
    }

    IssueMentions mentions(boolean commits) {
        return new IssueMentions(
                numbers,
                occurrences,
                links.values().stream()
                        .map(link -> new IssueMentions.Elsewhere(link.reference(), link.closing()))
                        .toList(),
                commits);
    }

    // Store positions instead of copying words from another source into this one.
    void recordOccurrences(ObjectNode root) {
        if (occurrences.isEmpty()) return;
        var array = root.putArray("references");
        for (var occurrence : occurrences) {
            array.addObject()
                    .put("field", occurrence.field())
                    .put("start", occurrence.start())
                    .put("end", occurrence.end())
                    .put("number", occurrence.number())
                    .put("local", occurrence.local());
        }
    }

    List<UnreadIssue> record(ObjectNode root, RepositoryMonitorQuery monitors, long workspaceId, long connectionId) {
        if (links.isEmpty()) return List.of();
        var connected = new TreeSet<String>(String.CASE_INSENSITIVE_ORDER);
        connected.addAll(monitors.monitoredPaths(workspaceId, connectionId));
        var shown = root.putArray("otherRepositories");
        if (links.size() > LIMIT) root.put("otherRepositoriesOmitted", links.size() - LIMIT);
        return links.values().stream()
                .limit(LIMIT)
                .map(link -> {
                    shown.addObject().put("reference", link.reference()).put("closing", link.closing());
                    return new UnreadIssue(
                            link.reference(),
                            connected.contains(link.path())
                                    ? UnreadIssue.Reason.NOT_OPENED
                                    : UnreadIssue.Reason.NO_ACCESS);
                })
                .toList();
    }
}
