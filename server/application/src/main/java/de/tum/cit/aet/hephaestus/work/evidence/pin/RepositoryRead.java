package de.tum.cit.aet.hephaestus.work.evidence.pin;

import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.work.evidence.HiddenCharacters;
import de.tum.cit.aet.hephaestus.work.evidence.PinnedSources;
import de.tum.cit.aet.hephaestus.work.evidence.SourceOperations;
import de.tum.cit.aet.hephaestus.work.evidence.SourceOperations.Entry;
import de.tum.cit.aet.hephaestus.work.evidence.SourceOperations.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;

/**
 * Answers from one pinned commit. A search returns the lines around each match. The receipt names each file whose text
 * the answer needed and could not read, so a gap in one file never makes the whole repository unreadable.
 */
final class RepositoryRead {
    private static final int MAX_PAGES = 64;
    private static final int MAX_CHARS = 128 * 1024;
    private static final int MAX_WINDOW_CHARS = 32 * 1024;
    private static final int MAX_WINDOWS = 12;
    private static final int CONTEXT_LINES = 12;
    private static final int LISTED_PATHS = 500;
    /** One request reads at most this much text, then gives a cursor. */
    private static final long MAX_SCANNED = 256L * 1024 * 1024;

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final SourceOperations.Tree tree;
    private final String snapshot;
    private final Files files;
    private final Map<String, Entry> changed = new HashMap<>();

    RepositoryRead(SourceOperations.Section section, SourceOperations.Tree tree, String snapshot, Files files) {
        this.tree = tree;
        this.snapshot = snapshot;
        this.files = files;
        for (var entry : section.entries()) changed.put(entry.path(), entry);
    }

    static boolean answers(EvidenceQuery request) {
        return Set.of("source", "list", "search", "range").contains(request.op());
    }

    JsonNode read(JsonNode pin, JsonNode query, EvidenceQuery request) {
        var answer = new Answer(request);
        switch (request.op()) {
            case "source" -> source(answer);
            case "list" -> list(answer, request);
            case "range" -> range(answer, query);
            default -> search(answer, request);
        }
        return answer.result(pin, query, files.list().size());
    }

    Optional<Entry> entry(String path, String source) {
        if (path.equals(OVERVIEW)) {
            var overview = overview();
            return overview.source().equals(source) ? Optional.of(overview) : Optional.empty();
        }
        return files.list().stream()
                .filter(file -> file.path().equals(path) && source(file).equals(source))
                .findFirst()
                .flatMap(file -> Optional.ofNullable(files.text(file)).map(text -> entry(file, text)));
    }

    private static final String OVERVIEW = "item/repository.json";

    /**
     * What the commit holds and which files have no readable text. It stands for a repository that is too large to send,
     * and is complete: a search or a range names the gap if it needs a file that cannot be read.
     */
    private void source(Answer answer) {
        answer.scanned = files.list().size();
        answer.add(overview(), 1, overview().text());
    }

    private Entry overview() {
        var record = JSON.createObjectNode();
        record.put("commit", tree.revision());
        record.put("files", files.list().size());
        var unreadable = record.putArray("textNotReadable");
        var other = record.putObject("withoutText");
        int left = LISTED_PATHS;
        var counts = new TreeMap<String, Integer>();
        for (var file : files.list()) {
            var why = file.unreadable();
            if (why == null) continue;
            if (!file.holdsText()) counts.merge(why, 1, Integer::sum);
            else if (left-- > 0) unreadable.addObject().put("path", file.path()).put("why", why);
        }
        if (left < 0) record.put("moreNotReadable", -left);
        counts.forEach(other::put);
        record.put("note", "Use list to see each path. Use search and range to read any file.");
        String text = record.toPrettyString();
        return new Entry(
                identity(OVERVIEW, text),
                tree.revision(),
                OVERVIEW,
                text,
                null,
                null,
                null,
                List.of(),
                tree.kind(),
                null,
                List.of());
    }

    private void list(Answer answer, EvidenceQuery request) {
        var all = files.list();
        int i = request.start();
        while (i < all.size()) {
            var lines = new StringBuilder();
            int listed = 0;
            int next = i;
            for (; next < all.size() && listed < LISTED_PATHS; next++) {
                var file = all.get(next);
                if (!request.paths().test(file.path())) continue;
                if (listed++ > 0) lines.append('\n');
                lines.append(file.path());
                if (file.unreadable() != null)
                    lines.append("\t[").append(file.unreadable()).append(']');
            }
            if (listed > 0) {
                String text = lines.toString();
                var page = new Entry(
                        identity("list", text),
                        tree.revision(),
                        ".",
                        text,
                        null,
                        null,
                        null,
                        List.of(),
                        tree.kind(),
                        null,
                        List.of());
                if (!answer.add(page, 1, text)) {
                    answer.stopAt(i);
                    return;
                }
            }
            answer.scanned += next - i;
            i = next;
        }
    }

    private void range(Answer answer, JsonNode query) {
        String path = EvidenceQuery.text(query, "path");
        var file = files.list().stream()
                .filter(candidate -> candidate.path().equals(path))
                .findFirst()
                .orElseThrow(EvidenceQuery::invalid);
        answer.scanned = 1;
        var entry = open(answer, file);
        if (entry == null) {
            if (answer.unreadable.isEmpty()) answer.unreadable.add(path + ": " + file.unreadable());
            return;
        }
        int last = 1 + (int) entry.text().chars().filter(c -> c == '\n').count();
        int from = EvidenceQuery.line(query, "from");
        if (from > last) throw EvidenceQuery.invalid();
        String text = PinnedSources.lines(entry.text(), from, Math.min(last, EvidenceQuery.line(query, "to")));
        if (text.length() > MAX_CHARS || !answer.add(entry, from, text)) answer.tooLarge.add(path);
    }

    private void search(Answer answer, EvidenceQuery request) {
        var pattern = request.pattern();
        if (pattern == null) throw EvidenceQuery.invalid();
        var all = files.list();
        long read = 0;
        for (int i = request.start(); i < all.size(); i++) {
            var file = all.get(i);
            if (request.paths().test(file.path())) {
                if (read > 0 && read + file.bytes() > MAX_SCANNED) {
                    answer.stopAt(i);
                    return;
                }
                read += file.unreadable() == null ? file.bytes() : 0;
                var entry = open(answer, file);
                if (entry != null && !matches(answer, entry, pattern)) {
                    answer.stopAt(i);
                    return;
                }
            }
            answer.scanned++;
        }
    }

    /** False if the matches of this file do not fit after the pages before them. */
    private static boolean matches(Answer answer, Entry entry, Pattern pattern) {
        String text = entry.text();
        var found = EvidenceQuery.matches(pattern, text);
        if (found == null) {
            answer.tooLarge.add(entry.path() + ": the pattern needs too many steps");
            return true;
        }
        if (found.isEmpty()) return true;
        int[] starts = lineStarts(text);
        var windows = new ArrayList<int[]>();
        int more = 0;
        for (int at : found) {
            int line = Arrays.binarySearch(starts, at);
            line = line >= 0 ? line : -line - 2;
            int from = Math.max(0, line - CONTEXT_LINES);
            int to = Math.min(starts.length - 1, line + CONTEXT_LINES);
            var last = windows.isEmpty() ? null : windows.getLast();
            if (last != null && from <= last[1] + 1) last[1] = Math.max(last[1], to);
            else if (windows.size() < MAX_WINDOWS) windows.add(new int[] {from, to});
            else more++;
        }
        var kept = new ArrayList<Entry>();
        var lines = new ArrayList<Integer>();
        int chars = 0;
        for (var window : windows) {
            String part = PinnedSources.lines(text, window[0] + 1, window[1] + 1);
            if (part.length() > MAX_WINDOW_CHARS) {
                more++;
                continue;
            }
            chars += part.length();
            lines.add(window[0] + 1);
            kept.add(with(entry, part));
        }
        if (!answer.fits(kept.size(), chars)) return false;
        for (int i = 0; i < kept.size(); i++)
            answer.add(entry, lines.get(i), kept.get(i).text());
        if (more > 0) answer.tooLarge.add(more + " more matches in " + entry.path());
        return true;
    }

    private static int[] lineStarts(String text) {
        var starts = new ArrayList<Integer>(List.of(0));
        for (int at = text.indexOf('\n'); at >= 0; at = text.indexOf('\n', at + 1)) starts.add(at + 1);
        return starts.stream().mapToInt(Integer::intValue).toArray();
    }

    private static Entry with(Entry entry, String text) {
        return new Entry(
                entry.source(),
                entry.revision(),
                entry.path(),
                text,
                entry.author(),
                entry.base(),
                entry.index(),
                entry.symbols(),
                entry.kind(),
                entry.side(),
                entry.writers());
    }

    /** Null for a file without text. Names a file whose text exists and cannot be read. */
    private @Nullable Entry open(Answer answer, SourceOperations.TreeFile file) {
        var known = changed.get(file.path());
        if (known != null) return known;
        if (file.unreadable() != null) {
            if (file.holdsText()) answer.unreadable.add(file.path() + ": " + file.unreadable());
            return null;
        }
        var text = files.text(file);
        if (text == null) {
            answer.unreadable.add(file.path() + ": not UTF-8 text");
            return null;
        }
        return entry(file, text);
    }

    private Entry entry(SourceOperations.TreeFile file, String text) {
        return new Entry(
                source(file),
                tree.revision(),
                file.path(),
                text,
                null,
                null,
                null,
                List.of(),
                tree.kind(),
                null,
                List.of());
    }

    private String source(SourceOperations.TreeFile file) {
        return identity(file.path(), file.object());
    }

    private String identity(String path, String content) {
        return new CanonicalDigest()
                .add("tree")
                .add(snapshot)
                .add(tree.kind().value())
                .add(tree.revision())
                .add(path)
                .add(content)
                .hex();
    }

    private static final class Answer {
        private final EvidenceQuery request;
        private final String id;
        private final ArrayNode pages = JsonNodeFactory.instance.arrayNode();
        private final List<String> unreadable = new ArrayList<>();
        private final List<String> tooLarge = new ArrayList<>();
        private int chars;
        private int scanned;
        private @Nullable Integer next;

        Answer(EvidenceQuery request) {
            this.request = request;
            this.id = new CanonicalDigest()
                    .add("receipt")
                    .add(request.key())
                    .addInt(request.start())
                    .hex();
        }

        boolean fits(int count, int length) {
            return pages.isEmpty() || (pages.size() + count <= MAX_PAGES && chars + length <= MAX_CHARS);
        }

        boolean add(Entry entry, int from, String text) {
            if (!fits(1, text.length())) return false;
            chars += text.length();
            pages.addObject()
                    .put("id", id + "." + pages.size())
                    .put("path", entry.path())
                    .put("source", entry.source())
                    .put("revision", entry.revision())
                    .put("text", text)
                    .put("plain", HiddenCharacters.mark(text))
                    .put("receipt", id)
                    .put("from", from)
                    .put("to", from + (int) text.chars().filter(c -> c == '\n').count());
            return true;
        }

        void stopAt(int index) {
            next = index;
        }

        JsonNode result(JsonNode pin, JsonNode query, int files) {
            boolean gaps = !unreadable.isEmpty() || !tooLarge.isEmpty();
            boolean complete = !gaps && next == null && !request.incomplete();
            var result = JsonNodeFactory.instance.objectNode();
            var receipt = result.putObject("receipt");
            result.set("pages", pages);
            receipt.put("id", id);
            receipt.set("pin", pin);
            receipt.put("scope", request.scope());
            receipt.set("query", query);
            if (next != null)
                receipt.put("cursor", EvidenceQuery.cursor(request.key(), next, gaps || request.incomplete()));
            receipt.put("scanned", scanned).put("matches", pages.size());
            receipt.put("status", complete ? "complete" : "partial");
            receipt.put("total", files);
            var omitted = receipt.putArray("omitted");
            PinnedRead.name(omitted, unreadable, "INCOMPLETE");
            PinnedRead.name(omitted, tooLarge, "RESOURCE_LIMIT");
            if (!complete && omitted.isEmpty()) omitted.addObject().put("reason", "INCOMPLETE");
            return result;
        }
    }
}
