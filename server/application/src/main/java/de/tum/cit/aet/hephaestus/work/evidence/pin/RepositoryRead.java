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
    private static final int MAX_CHARS = Passage.MAX_CHARS;
    /** After this many unreadable files the answer gives a cursor, so that each of them gets its name. */
    private static final int MAX_NAMED = 50;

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
            case "range" -> range(answer, request, query);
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
                    answer.stopAt(i, 0);
                    return;
                }
            }
            answer.scanned += next - i;
            i = next;
        }
    }

    private void range(Answer answer, EvidenceQuery request, JsonNode query) {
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
        int left = answer.add(entry, Passage.of(text, from), request.part());
        if (left > 0) answer.stopAt(0, left);
    }

    private void search(Answer answer, EvidenceQuery request) {
        var pattern = request.pattern();
        if (pattern == null) throw EvidenceQuery.invalid();
        var all = files.list();
        long read = 0;
        for (int i = request.start(); i < all.size(); i++) {
            var file = all.get(i);
            if (request.paths().test(file.path())) {
                if ((read > 0 && read + file.bytes() > MAX_SCANNED) || answer.gaps() >= MAX_NAMED) {
                    answer.stopAt(i, 0);
                    return;
                }
                read += file.unreadable() == null ? file.bytes() : 0;
                var entry = open(answer, file);
                if (entry != null) {
                    var found = passages(answer, entry, pattern);
                    int left = answer.add(entry, found, i == request.start() ? request.part() : 0);
                    if (left >= 0) {
                        answer.stopAt(i, left);
                        return;
                    }
                }
            }
            answer.scanned++;
        }
    }

    /** The lines around each match. */
    private static List<Passage> passages(Answer answer, Entry entry, Pattern pattern) {
        String text = entry.text();
        var found = EvidenceQuery.matches(pattern, text);
        if (found == null) {
            answer.tooLarge.add(entry.path() + ": the pattern needs too many steps");
            return List.of();
        }
        if (found.isEmpty()) return List.of();
        int[] starts = lineStarts(text);
        var windows = new ArrayList<int[]>();
        for (int at : found) {
            int line = Arrays.binarySearch(starts, at);
            line = line >= 0 ? line : -line - 2;
            int from = Math.max(0, line - CONTEXT_LINES);
            int to = Math.min(starts.length - 1, line + CONTEXT_LINES);
            var last = windows.isEmpty() ? null : windows.getLast();
            if (last != null && from <= last[1] + 1) last[1] = Math.max(last[1], to);
            else windows.add(new int[] {from, to});
        }
        return windows.stream()
                .flatMap(window ->
                        Passage.of(PinnedSources.lines(text, window[0] + 1, window[1] + 1), window[0] + 1).stream())
                .toList();
    }

    private static int[] lineStarts(String text) {
        var starts = new ArrayList<Integer>(List.of(0));
        for (int at = text.indexOf('\n'); at >= 0; at = text.indexOf('\n', at + 1)) starts.add(at + 1);
        return starts.stream().mapToInt(Integer::intValue).toArray();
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
        private @Nullable String next;

        Answer(EvidenceQuery request) {
            this.request = request;
            this.id = request.receipt();
        }

        /** The first passage that does not fit, or -1. */
        int add(Entry entry, List<Passage> passages, int first) {
            if (first > 0 && first >= passages.size()) throw EvidenceQuery.invalid();
            for (int i = first; i < passages.size(); i++) {
                if (!add(entry, passages.get(i).from(), passages.get(i).text())) return i;
            }
            return -1;
        }

        int gaps() {
            return unreadable.size() + tooLarge.size();
        }

        boolean add(Entry entry, int from, String text) {
            if (!pages.isEmpty() && (pages.size() >= MAX_PAGES || chars + text.length() > MAX_CHARS)) return false;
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

        void stopAt(int index, int part) {
            next = EvidenceQuery.cursor(request.key(), index, part, gaps() > 0 || request.incomplete());
        }

        JsonNode result(JsonNode pin, JsonNode query, int files) {
            boolean complete = gaps() == 0 && next == null && !request.incomplete();
            var result = JsonNodeFactory.instance.objectNode();
            var receipt = result.putObject("receipt");
            result.set("pages", pages);
            receipt.put("id", id);
            receipt.set("pin", pin);
            receipt.put("scope", request.scope());
            receipt.set("query", query);
            if (next != null) receipt.put("cursor", next);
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
