package de.tum.cit.aet.hephaestus.work.evidence.pin;

import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.work.evidence.SourceOperations;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Only predicates over manifest entries. No path reaches the filesystem. */
record EvidenceQuery(
        String op,
        String scope,
        String key,
        int start,
        int part,
        boolean incomplete,
        Predicate<SourceOperations.Entry> accepts,
        Predicate<String> paths,
        @Nullable Pattern pattern) {
    private static final JsonMapper RECORDS = JsonMapper.builder().build();
    private static final Pattern REFERENCE =
            Pattern.compile("#[0-9]+|/issues/[0-9]+|[A-Za-z][A-Za-z0-9]*-[0-9]+|(?:^|/)[0-9]+(?:$|[-_/])");

    static boolean referenceSearch(JsonNode query) {
        return "issueReference".equals(query.path("mode").asString(""));
    }

    private static boolean hasReference(SourceOperations.Entry entry) {
        if (!entry.path().equals("item/record.json")) return false;
        var record = RECORDS.readTree(entry.text());
        for (String field : Set.of("title", "body", "headBranch")) {
            var value = record.path(field);
            if (!value.isString()) throw invalid();
            if (REFERENCE.matcher(value.asString()).find()) return true;
        }
        return false;
    }

    /** Whether the commit in {@code entry} touches {@code path}, also under the name that it had before. */
    private static boolean changes(SourceOperations.Entry entry, String path) {
        return RECORDS.readTree(entry.text())
                .path("files")
                .valueStream()
                .anyMatch(file -> path.equals(file.path("path").asString(""))
                        || path.equals(file.path("oldPath").asString("")));
    }

    static final Set<String> SCOPES = Set.of(
            "record",
            "discussion",
            "decisions",
            "issues",
            "commits",
            "change",
            "repository",
            "tests",
            "document",
            "answer");

    static EvidenceQuery parse(JsonNode query, String binding) {
        String op = text(query, "op");
        String scope = switch (op) {
            case "source", "search" -> text(query, "scope");
            case "diff" -> "change";
            case "history" -> "commits";
            case "list", "references", "range" -> "repository";
            default -> throw invalid();
        };
        if (!SCOPES.contains(scope)) throw invalid();
        var fields = switch (op) {
            case "source" -> Set.of("op", "scope", "cursor");
            case "list" -> Set.of("op", "root", "glob", "cursor");
            case "search" -> Set.of("op", "scope", "mode", "pattern", "glob", "cursor");
            case "diff" -> Set.of("op", "base", "glob", "cursor");
            case "range" -> Set.of("op", "path", "from", "to", "cursor");
            case "history" -> Set.of("op", "path", "cursor");
            default -> Set.of("op", "symbol", "index", "cursor");
        };
        if (!fields.containsAll(query.propertyNames())) throw invalid();
        var digest = new CanonicalDigest().add(binding);
        for (String name : new TreeSet<>(query.propertyNames())) {
            if (!name.equals("cursor")) digest.add(name).add(query.path(name).toString());
        }
        String key = digest.hex();
        int start = 0;
        int part = 0;
        boolean incomplete = false;
        if (query.has("cursor")) {
            String cursor = text(query, "cursor");
            int separator = cursor.indexOf('.');
            if (separator <= 0) throw invalid();
            String place = cursor.substring(0, separator);
            int inside = place.indexOf('_');
            start = Integer.parseInt(inside < 0 ? place : place.substring(0, inside));
            part = inside < 0 ? 0 : Integer.parseInt(place.substring(inside + 1));
            incomplete = cursor.equals(cursor(key, start, part, true));
            if (start < 0
                    || part < 0
                    || start + part == 0
                    || (!incomplete && !cursor.equals(cursor(key, start, part, false)))) throw invalid();
        }
        Predicate<String> paths = path -> true;
        Pattern searched = null;
        Predicate<SourceOperations.Entry> filter = switch (op) {
            case "list" -> {
                String root = query.path("root").isString() ? query.path("root").asString() : text(query, "root");
                if (root.isEmpty() || root.equals(".")) yield entry -> true;
                path(root);
                paths = path -> path.startsWith(root + "/");
                yield entry -> entry.path().startsWith(root + "/");
            }
            case "range", "history" -> {
                String path = text(query, "path");
                path(path);
                if (op.equals("range")) {
                    int from = line(query, "from");
                    int to = line(query, "to");
                    if (to < from || to - from >= 2000) throw invalid();
                }
                yield op.equals("range") ? entry -> path.equals(entry.path()) : entry -> changes(entry, path);
            }
            case "diff" -> {
                String base = text(query, "base");
                yield entry -> base.equals(entry.base());
            }
            case "references" -> {
                String symbol = text(query, "symbol");
                String index = text(query, "index");
                // A repository has no index of names. It answers with each line that holds the whole name.
                searched = Pattern.compile(symbol, Pattern.LITERAL);
                yield entry -> index.equals(entry.index()) && entry.symbols().contains(symbol);
            }
            case "search" -> {
                String pattern = text(query, "pattern");
                if (pattern.length() > 256) throw invalid();
                yield switch (text(query, "mode")) {
                    case "issueReference" -> {
                        if (!scope.equals("record") || !pattern.equals("issue reference") || query.has("glob"))
                            throw invalid();
                        yield EvidenceQuery::hasReference;
                    }
                    case "literal" -> {
                        searched = Pattern.compile(pattern, Pattern.LITERAL);
                        yield entry -> entry.text().contains(pattern);
                    }
                    case "regex" -> {
                        // Repetition of groups uses recursive matching. Only allow repetition of individual atoms.
                        if (pattern.contains("(") || pattern.contains(")") || pattern.contains("{")) throw invalid();
                        searched = Pattern.compile(pattern, Pattern.MULTILINE);
                        // The reader runs the pattern, because it must name each text that takes too many steps.
                        yield entry -> true;
                    }
                    default -> throw invalid();
                };
            }
            default -> entry -> true;
        };
        if (query.has("glob")) {
            var matches = glob(text(query, "glob"));
            Predicate<SourceOperations.Entry> inGlob = entry -> matches.test(entry.path());
            filter = inGlob.and(filter);
            paths = paths.and(matches);
        }
        return new EvidenceQuery(op, scope, key, start, part, incomplete, filter, paths, searched);
    }

    /** @param part the page inside the entry at {@code start} from which the next answer goes on */
    static String cursor(String key, int start, int part, boolean incomplete) {
        var digest = new CanonicalDigest().add(key).addInt(start).addInt(incomplete ? 1 : 0);
        if (part == 0) return start + "." + digest.hex();
        return start + "_" + part + "." + digest.addInt(part).hex();
    }

    String receipt() {
        var digest = new CanonicalDigest().add("receipt").add(key).addInt(start);
        return (part == 0 ? digest : digest.addInt(part)).hex();
    }

    boolean regex() {
        return pattern != null && (pattern.flags() & Pattern.LITERAL) == 0;
    }

    private static Predicate<String> glob(String pattern) {
        path(pattern);
        if (pattern.length() > 256) throw invalid();
        var regex = new StringBuilder("\\A");
        for (int i = 0; i < pattern.length(); i++) {
            if (pattern.startsWith("**/", i)) {
                regex.append("(?:.*/)?");
                i += 2;
            } else if (pattern.startsWith("**", i)) {
                regex.append(".*");
                i++;
            } else if (pattern.charAt(i) == '*') regex.append("[^/]*");
            else if (pattern.charAt(i) == '?') regex.append("[^/]");
            else regex.append(Pattern.quote(pattern.substring(i, i + 1)));
        }
        // A path has at most 1024 characters. Each one gets its own budget, so a large repository can be listed.
        var compiled = Pattern.compile(regex.append("\\z").toString());
        return value -> bounded(compiled).test(value);
    }

    /** The places in {@code text} that this query looks for, or null as {@link #matches} says. */
    @Nullable
    List<Integer> find(String text) {
        if (pattern == null) throw invalid();
        var found = matches(pattern, text);
        if (found != null && op.equals("references")) {
            int length = pattern.pattern().length();
            found.removeIf(at -> insideName(text, at) || insideName(text, at + length));
        }
        return found;
    }

    /** Whether a name goes on across {@code at}, so that {@code read} is not found in {@code readAll}. */
    private static boolean insideName(String text, int at) {
        return at > 0
                && at < text.length()
                && Character.isJavaIdentifierPart(text.codePointBefore(at))
                && Character.isJavaIdentifierPart(text.codePointAt(at));
    }

    /** Where the pattern starts to match, or null when the text takes more steps than one file may. */
    static @Nullable List<Integer> matches(Pattern pattern, String text) {
        var found = new ArrayList<Integer>();
        boolean literal = (pattern.flags() & Pattern.LITERAL) != 0;
        try {
            var matcher = pattern.matcher(literal ? text : new Input(text, new Budget()));
            while (matcher.find()) found.add(matcher.start());
        } catch (IllegalArgumentException exhausted) {
            return null;
        }
        return found;
    }

    private static Predicate<String> bounded(Pattern pattern) {
        var budget = new Budget();
        return value -> pattern.matcher(new Input(value, budget)).find();
    }

    private static final class Budget {
        private int left = 8_000_000;
    }

    private record Input(String text, Budget budget) implements CharSequence {
        @Override
        public int length() {
            return text.length();
        }

        @Override
        public char charAt(int index) {
            if (--budget.left < 0) throw invalid();
            return text.charAt(index);
        }

        @Override
        public CharSequence subSequence(int start, int end) {
            return new Input(text.substring(start, end), budget);
        }
    }

    static void path(String value) {
        if (value.length() > 1024 || value.contains("\\") || value.chars().anyMatch(Character::isISOControl))
            throw invalid();
        for (var part : value.split("/", -1)) {
            if (part.isBlank() || part.equals("..") || part.equals(".")) throw invalid();
        }
    }

    static String text(JsonNode node, String name) {
        var field = node.path(name);
        if (!field.isString() || field.asString().isBlank() || field.asString().length() > 1024) throw invalid();
        return field.asString();
    }

    static int line(JsonNode node, String name) {
        var field = node.path(name);
        if (!field.isIntegralNumber() || !field.canConvertToInt() || field.asInt() < 1) throw invalid();
        return field.asInt();
    }

    static IllegalArgumentException invalid() {
        return new IllegalArgumentException("Invalid evidence request");
    }
}
