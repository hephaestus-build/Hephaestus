package de.tum.cit.aet.hephaestus.work.scm.domain.capture;

import de.tum.cit.aet.hephaestus.work.evidence.UnreadIssue;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryMonitorQuery;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import org.commonmark.node.AbstractVisitor;
import org.commonmark.node.Link;
import org.commonmark.node.Text;
import org.commonmark.parser.Parser;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.node.ObjectNode;

/** Parses the work itself. Only numbers in the work's repository ever reach the issue lookup. */
final class IssueReferences {
    private static final int LIMIT = 20;
    private static final Parser MARKDOWN = Parser.builder().build();
    static final Pattern HTML_COMMENT = Pattern.compile("<!--.*?-->", Pattern.DOTALL);
    private static final Pattern HOST = Pattern.compile("(?i)^https?://([^/\\s?#]+?)/");
    private static final String PATH = "[\\w.-]++(?:/[\\w.-]++){1,31}";
    private static final Pattern LINK =
            Pattern.compile("(?i)(?<![\\w/.-])(?<closing>(?:close[sd]?|fix(?:e[sd])?|resolve[sd]?)\\b\\s*+:?\\s*+)?"
                    + "(?:https?://(?<host>[^/\\s?#]+)/(?<path>" + PATH + ")/(?:-/)?(?:issues|work_items)/"
                    + "|(?<short>" + PATH + ")#)(?<number>\\d{1,10})(?![\\w-]|\\.\\d)");

    private record Reference(String path, String reference, boolean closing) {}

    private final Map<String, Reference> links = new LinkedHashMap<>();
    private final String own;
    private final String host;

    IssueReferences(ScmCaptureContext context) {
        var work = context.work();
        own = work.repositoryPath();
        var url = work.url();
        var match = HOST.matcher(url == null ? "" : url);
        host = match.find() ? match.group(1) : "";
    }

    void collect(@Nullable String text, Set<Integer> numbers) {
        if (text == null || !text.contains("/")) return;
        // CommonMark treats a line that starts with an HTML comment as one block.
        var visible = HTML_COMMENT.matcher(text).replaceAll(" ").replace("<!--", " ");
        MARKDOWN.parse(visible).accept(new AbstractVisitor() {
            @Override
            public void visit(Text words) {
                collectLinks(words.getLiteral(), numbers);
            }

            @Override
            public void visit(Link link) {
                if (HOST.matcher(link.getDestination()).find()) collectLinks(link.getDestination(), numbers);
                visitChildren(link);
            }
        });
    }

    private void collectLinks(String text, Set<Integer> numbers) {
        var match = LINK.matcher(text);
        while (match.find()) {
            long number = Long.parseLong(match.group("number"));
            if (number == 0 || number > Integer.MAX_VALUE) continue;
            String path = match.group("short");
            if (match.group("host") != null) {
                if (!host.equalsIgnoreCase(match.group("host"))) continue;
                path = match.group("path");
                if (path != null && path.endsWith("/-")) path = path.substring(0, path.length() - 2);
            }
            if (path == null || path.startsWith("./") || path.startsWith("../")) continue;
            if (own.equalsIgnoreCase(path)) {
                numbers.add((int) number);
                continue;
            }
            if (!path.contains("/") || path.length() > 255) continue;
            String reference = path + "#" + number;
            links.merge(
                    reference.toLowerCase(Locale.ROOT),
                    new Reference(path, reference, match.group("closing") != null),
                    (first, next) -> first.closing() ? first : next);
        }
    }

    List<UnreadIssue> record(ObjectNode root, RepositoryMonitorQuery monitors, long workspaceId) {
        if (links.isEmpty()) return List.of();
        var connected = new TreeSet<String>(String.CASE_INSENSITIVE_ORDER);
        connected.addAll(monitors.monitoredPaths(workspaceId));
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
