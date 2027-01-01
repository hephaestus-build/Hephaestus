package de.tum.cit.aet.hephaestus.context.connections.integrations;

import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent.Format;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent.Part;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Location.Side;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/**
 * Cuts a location out of a part and finds the first location of a text. A changed file is a unified diff. A frame has
 * one line for each node: indent, key of the node, type, words.
 */
final class Passages {
    private static final Pattern HUNK = Pattern.compile("^@@ -([0-9]+)(?:,[0-9]+)? [+]([0-9]+)(?:,[0-9]+)? @@.*");
    private static final int AROUND_LINES = 3;
    private static final int CONTEXT = 32;

    private Passages() {}

    static Optional<String> cut(Part part, Location location) {
        if (part.format() == Format.UNREADABLE) return Optional.empty();
        // A region or a cell selects inside the part. Its passage is the part.
        var text = Optional.of(part.content());
        var side = location.side();
        var start = location.startLine();
        var end = location.endLine();
        if (side != null && start != null && end != null)
            text = text.flatMap(content -> part.partType().equals(PartType.CHANGED_FILE)
                    ? hunk(content, side, start, end)
                    : side == Side.NEW ? lines(content, start, end) : Optional.empty());
        var quote = location.quote();
        if (quote != null)
            text = text.flatMap(content -> {
                int at = quoted(content, quote, location.quoteBefore(), location.quoteAfter());
                if (at < 0) return Optional.empty();
                // Lines are already the passage. Words alone get the lines around them.
                return side != null ? Optional.of(content) : Optional.of(around(content, at, at + quote.length()));
            });
        return text;
    }

    static Optional<Location> find(Part part, String text) {
        if (text.isEmpty() || part.format() == Format.UNREADABLE) return Optional.empty();
        var lines = part.content().split("\n", -1);
        if (part.partType().equals(PartType.CHANGED_FILE)) {
            int before = 0;
            int after = 0;
            for (var line : lines) {
                var hunk = HUNK.matcher(line);
                if (hunk.matches()) {
                    before = Integer.parseInt(hunk.group(1));
                    after = Integer.parseInt(hunk.group(2));
                    continue;
                }
                if (before == 0 && after == 0) continue;
                boolean removed = line.startsWith("-");
                boolean added = line.startsWith("+");
                if (!line.startsWith("\\") && index(line.isEmpty() ? line : line.substring(1), text) >= 0)
                    return Optional.of(
                            removed
                                    ? Location.lines(Side.OLD, before, before)
                                    : Location.lines(Side.NEW, after, after));
                if (line.startsWith("\\")) continue;
                if (!added) before++;
                if (!removed) after++;
            }
            return Optional.empty();
        }
        if (part.partType().equals(PartType.FILE)) {
            for (int i = 0; i < lines.length; i++)
                if (index(lines[i], text) >= 0) return Optional.of(Location.lines(Side.NEW, i + 1, i + 1));
            return Optional.empty();
        }
        var content = part.content();
        int at = index(content, text);
        if (at < 0) return Optional.empty();
        int end = at + text.length();
        return Optional.of(Location.text(
                content.substring(at, end),
                at == 0 ? null : content.substring(back(content, at), at),
                end == content.length() ? null : content.substring(end, forward(content, end))));
    }

    private static int back(String content, int at) {
        int from = Math.max(0, at - CONTEXT);
        return from > 0 && Character.isLowSurrogate(content.charAt(from)) ? from + 1 : from;
    }

    private static int forward(String content, int end) {
        int to = Math.min(content.length(), end + CONTEXT);
        return to < content.length() && Character.isLowSurrogate(content.charAt(to)) ? to - 1 : to;
    }

    /** The place of these words. The words before and after choose between two places with the same words. */
    private static int quoted(String content, String quote, @Nullable String before, @Nullable String after) {
        for (int at = content.indexOf(quote); at >= 0; at = content.indexOf(quote, at + 1)) {
            if ((before == null || content.substring(0, at).endsWith(before))
                    && (after == null || content.startsWith(after, at + quote.length()))) return at;
        }
        return -1;
    }

    private static int index(String content, String text) {
        for (int at = 0; at + text.length() <= content.length(); at++)
            if (content.regionMatches(true, at, text, 0, text.length())) return at;
        return -1;
    }

    private static String around(String content, int from, int to) {
        int start = from;
        for (int seen = 0; start > 0; start--) if (content.charAt(start - 1) == '\n' && ++seen > 1) break;
        int end = to;
        for (int seen = 0; end < content.length(); end++) if (content.charAt(end) == '\n' && ++seen > 1) break;
        return content.substring(start, end);
    }

    private static Optional<String> lines(String content, int start, int end) {
        var lines = content.split("\n", -1);
        if (end > lines.length) return Optional.empty();
        int from = Math.max(1, start - AROUND_LINES);
        int to = Math.min(lines.length, end + AROUND_LINES);
        return Optional.of(String.join("\n", List.of(lines).subList(from - 1, to)));
    }

    /** The lines of one side with the lines around them, as a hunk with its own header. */
    private static Optional<String> hunk(String patch, Side side, int start, int end) {
        record Line(int before, int after, String text) {}
        var all = new ArrayList<Line>();
        int before = 0;
        int after = 0;
        for (var line : patch.split("\n", -1)) {
            var header = HUNK.matcher(line);
            if (header.matches()) {
                before = Integer.parseInt(header.group(1));
                after = Integer.parseInt(header.group(2));
                continue;
            }
            if ((before == 0 && after == 0) || line.startsWith("\\")) continue;
            boolean removed = line.startsWith("-");
            boolean added = line.startsWith("+");
            if (!removed && !added && !line.startsWith(" ") && !line.isEmpty()) continue;
            all.add(new Line(added ? 0 : before, removed ? 0 : after, line));
            if (!added) before++;
            if (!removed) after++;
        }
        int first = -1;
        int last = -1;
        int found = 0;
        for (int i = 0; i < all.size(); i++) {
            int number = side == Side.OLD ? all.get(i).before() : all.get(i).after();
            if (number < start || number > end) continue;
            if (first < 0) first = i;
            last = i;
            found++;
        }
        if (found != end - start + 1) return Optional.empty();
        int from = Math.max(0, first - AROUND_LINES);
        int to = Math.min(all.size(), last + 1 + AROUND_LINES);
        var shown = all.subList(from, to);
        int oldStart = shown.stream()
                .mapToInt(Line::before)
                .filter(n -> n > 0)
                .findFirst()
                .orElse(0);
        int newStart = shown.stream()
                .mapToInt(Line::after)
                .filter(n -> n > 0)
                .findFirst()
                .orElse(0);
        long oldCount = shown.stream().filter(line -> line.before() > 0).count();
        long newCount = shown.stream().filter(line -> line.after() > 0).count();
        var text = new StringBuilder("@@ -" + oldStart + "," + oldCount + " +" + newStart + "," + newCount + " @@");
        for (var line : shown) text.append('\n').append(line.text());
        return Optional.of(text.toString());
    }
}
