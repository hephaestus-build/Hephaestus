package de.tum.cit.aet.hephaestus.learning.version;

import de.tum.cit.aet.hephaestus.learning.contract.WorkflowMetaDTO;
import de.tum.cit.aet.hephaestus.learning.contract.WorkflowMetaDTO.PhaseDTO;
import de.tum.cit.aet.hephaestus.learning.version.dto.DefinitionSlugs;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.core.json.JsonReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Reads workflow metadata without executing TypeScript. */
@Component
class WorkflowFiles {
    static final String ENTRY = "workflow.ts";
    /** What a Workflow reads and asks. Its method is then the one that the runtime generated, or one of its own. */
    static final String CRITERIA = "criteria.json";

    private static final String FROZEN = "workflows/";
    private static final int MAX_FILES = 64;
    private static final Pattern PATH = Pattern.compile("(?:[A-Za-z0-9_-]+/)*[A-Za-z0-9_.-]+\\.ts");
    private static final Pattern KEY = Pattern.compile(DefinitionSlugs.DEFINITION_PATTERN);
    // Possessive, so that a long prompt is read in a loop and not on the stack.
    private static final Pattern TOKEN = Pattern.compile("\\s++|//[^\\n]*+|/\\*[\\s\\S]*?\\*/"
            + "|\"(?:\\\\[\\s\\S]|[^\"\\\\\\n])*+\"|'(?:\\\\[\\s\\S]|[^'\\\\\\n])*+'"
            + "|`(?:\\\\[\\s\\S]|[^`\\\\])*+`|[A-Za-z_$][\\w$]*+|[\\s\\S]");
    private static final Pattern REGEX =
            Pattern.compile("/(?![*/])(?:\\\\.|\\[(?:\\\\.|[^\\]\\\\\\n])*+]|[^/\\\\\\[\\n])++/[a-z]*+");
    private static final Set<String> BEFORE_A_VALUE = Set.of(
            "return", "typeof", "case", "in", "of", "instanceof", "new", "delete", "void", "throw", "await", "else");

    private final JsonMapper json;

    WorkflowFiles(JsonMapper json) {
        this.json = json.rebuild()
                .enable(
                        JsonReadFeature.ALLOW_UNQUOTED_PROPERTY_NAMES, JsonReadFeature.ALLOW_SINGLE_QUOTES,
                        JsonReadFeature.ALLOW_TRAILING_COMMA, JsonReadFeature.ALLOW_JAVA_COMMENTS)
                .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
                .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .build();
    }

    record Checked(SortedMap<String, String> files, WorkflowMetaDTO meta, String digest) {}

    Checked check(Map<String, String> authored) {
        return check(authored, ignored -> null);
    }

    Checked check(Map<String, String> authored, Function<String, @Nullable Map<String, String>> resolve) {
        var files = new TreeMap<String, String>();
        var folded = new HashSet<String>();
        for (var file : authored.entrySet()) {
            var path = file.getKey();
            var text = file.getValue();
            if (path == null || text == null) throw problem(ENTRY, "", 0, "Give each workflow file a path and text.");
            if (!PATH.matcher(path).matches() || path.contains("..") || path.startsWith(FROZEN))
                throw problem(path, text, 0, "Choose a TypeScript file path in this workflow.");
            if (!folded.add(path.toLowerCase(Locale.ROOT)))
                throw problem(path, text, 0, "Another file has the same path with different capitalization.");
            if (!storable(text)) throw problem(path, text, 0, "Remove invalid characters from this file.");
            files.put(path, text.replace("\r\n", "\n").replace('\r', '\n'));
        }
        checkSize(files);
        var source = files.get(ENTRY);
        if (source == null) throw problem(ENTRY, "", 0, "Add workflow.ts.");
        if (files.size() == 1) {
            var shipped = ShippedWorkflows.matching(source);
            if (shipped != null) return shipped;
        }
        var meta = parseMeta(source);
        var phases = meta.phases().stream().map(PhaseDTO::title).collect(Collectors.toSet());
        var frozen = new TreeMap<String, String>();
        files.forEach((path, text) -> checkFile(path, text, files, phases, name -> {
            var dependency = resolve.apply(name);
            if (dependency == null) return true;
            if (!dependency.containsKey(ENTRY)) return false;
            dependency.forEach((dependencyPath, dependencyText) -> {
                frozen.put(FROZEN + name + "/" + dependencyPath, dependencyText);
            });
            return true;
        }));
        files.putAll(frozen);
        checkSize(files);
        return new Checked(Collections.unmodifiableSortedMap(files), meta, digest(files));
    }

    WorkflowMetaDTO meta(Map<String, String> files) {
        var criteria = files.get(CRITERIA);
        return criteria == null
                ? meta(Objects.requireNonNull(files.get(ENTRY)))
                : new WorkflowMetaDTO(json.readTree(criteria).required("name").asString(), List.of(), List.of());
    }

    WorkflowMetaDTO meta(String source) {
        var shipped = ShippedWorkflows.matching(source);
        return shipped == null ? parseMeta(source) : shipped.meta();
    }

    private WorkflowMetaDTO parseMeta(String source) {
        var tokens = tokens(source);
        for (int i = 0; i + 4 < tokens.size(); i++) {
            if (!at(tokens, i, "export", "const", "meta")) continue;
            if (!at(tokens, i + 3, "=", "{"))
                throw problem(ENTRY, source, tokens.get(i + 3).offset(), "Set meta to an object literal.");
            int start = tokens.get(i + 4).offset();
            int depth = 1;
            for (int end = i + 5; end < tokens.size(); end++) {
                var token = tokens.get(end);
                if (token.text().equals("{")) depth++;
                if (token.text().equals("}") && --depth == 0) {
                    if (end + 1 < tokens.size()
                            && !at(tokens, end + 1, "satisfies", "Meta")
                            && !Set.of(
                                            ";",
                                            "export",
                                            "import",
                                            "const",
                                            "function",
                                            "async",
                                            "type",
                                            "interface",
                                            "let",
                                            "class")
                                    .contains(tokens.get(end + 1).text()))
                        throw problem(ENTRY, source, tokens.get(end + 1).offset(), "Set meta to an object literal.");
                    return readMeta(source, start, token.offset() + 1);
                }
            }
            throw problem(ENTRY, source, start, "Close the meta object.");
        }
        throw problem(ENTRY, source, 0, "Export a meta object in workflow.ts.");
    }

    @SuppressWarnings("PMD.PreserveStackTrace") // The parser can quote the submitted workflow.
    private WorkflowMetaDTO readMeta(String source, int start, int end) {
        JsonNode node;
        try {
            node = json.readTree(source.substring(start, end));
        } catch (JacksonException invalid) {
            var location = invalid.getLocation();
            int offset = location == null ? 0 : (int) location.getCharOffset();
            throw problem(
                    ENTRY, source, start + Math.max(0, offset - 1), "Write meta as a literal with distinct fields.");
        }
        if (node.has("inputs") && node.path("roles").isObject()) {
            fields(source, start, node, Set.of("name", "inputs", "roles"));
            if (!node.path("inputs").isArray()
                    || node.path("inputs").valueStream().anyMatch(value -> !value.isString()))
                throw problem(ENTRY, source, start, "List the workflow inputs.");
            return new WorkflowMetaDTO(
                    requiredText(source, start, node.path("name"), "name"),
                    List.of(),
                    List.copyOf(node.path("roles").propertyNames()));
        }
        fields(source, start, node, Set.of("name", "phases", "models"));
        String name = requiredText(source, start, node.path("name"), "name");
        var phases = new ArrayList<PhaseDTO>();
        var seen = new HashSet<String>();
        var phaseValues = node.path("phases");
        if (!phaseValues.isArray()) throw problem(ENTRY, source, start, "Set phases to a list.");
        for (var phase : phaseValues) {
            fields(source, start, phase, Set.of("title", "detail"));
            var title = requiredText(source, start, phase.path("title"), "title");
            if (!seen.add(title)) throw problem(ENTRY, source, start, "Give each phase a distinct title.");
            phases.add(new PhaseDTO(title, optionalText(source, start, phase.path("detail"), "detail")));
        }
        var models = node.path("models");
        if (!models.isMissingNode() && (!models.isArray() || !models.isEmpty()))
            throw problem(ENTRY, source, start, "Leave models out or set it to [] for a workflow without agents.");
        return new WorkflowMetaDTO(name, List.copyOf(phases), models.isMissingNode() ? List.of("strong") : List.of());
    }

    private static void fields(String source, int offset, JsonNode node, Set<String> allowed) {
        if (!node.isObject() || node.propertyNames().stream().anyMatch(field -> !allowed.contains(field)))
            throw problem(ENTRY, source, offset, "Remove unknown fields from meta.");
    }

    private static @Nullable String optionalText(String source, int offset, JsonNode node, String field) {
        return node.isMissingNode() ? null : requiredText(source, offset, node, field);
    }

    private static String requiredText(String source, int offset, JsonNode node, String field) {
        if (!node.isString()
                || node.asString().isBlank()
                || !storable(node.asString())
                || node.asString().length() > 128
                || node.asString().contains("\n"))
            throw problem(ENTRY, source, offset, "Give " + field + " in 1 to 128 characters on one line.");
        return node.asString();
    }

    private void checkFile(
            String path,
            String source,
            Map<String, String> files,
            Set<String> phases,
            Function<String, Boolean> resolve) {
        var tokens = tokens(source);
        boolean exported = false;
        for (int i = 0; i < tokens.size(); i++) {
            var token = tokens.get(i);
            if (at(tokens, i, "export", "default")) exported = true;
            if (at(tokens, i, "import", "(")) throw problem(path, source, token.offset(), "Use a static import.");
            if ((token.text().equals("from")
                            && i + 1 < tokens.size()
                            && tokens.get(i + 1).quoted())
                    || (token.text().equals("import")
                            && i + 1 < tokens.size()
                            && tokens.get(i + 1).quoted())) {
                String name = literal(path, source, tokens.get(i + 1));
                if (!name.equals("@hephaestus/workflow") && !local(path, name, files))
                    throw problem(
                            path,
                            source,
                            tokens.get(i + 1).offset(),
                            "Import @hephaestus/workflow or a file in this workflow.");
            }
            if (token.text().equals("workflow")) {
                int argument = argument(tokens, i + 1);
                if (argument >= 0) {
                    if (argument + 1 >= tokens.size()
                            || !tokens.get(argument).quoted()
                            || !Set.of(",", ")")
                                    .contains(tokens.get(argument + 1).text()))
                        throw problem(path, source, token.offset(), "Call workflow with a literal name.");
                    var name = literal(path, source, tokens.get(argument));
                    if (!isKey(name) || !resolve.apply(name))
                        throw problem(path, source, tokens.get(argument).offset(), "Choose a workflow that exists.");
                }
            }
            if ((at(tokens, i, "phase", "(") || at(tokens, i, "phase", ":"))
                    && i + 2 < tokens.size()
                    && tokens.get(i + 2).quoted()
                    && !phases.contains(literal(path, source, tokens.get(i + 2))))
                throw problem(path, source, tokens.get(i + 2).offset(), "Choose a phase from meta.");
        }
        if (path.equals(ENTRY) && !exported) throw problem(path, source, 0, "Add a default export to workflow.ts.");
    }

    private static int argument(List<Token> tokens, int start) {
        int offset = start;
        if (at(tokens, offset, "<")) {
            int depth = 1;
            for (offset++; offset < tokens.size(); offset++) {
                if (at(tokens, offset, "<")) depth++;
                if (at(tokens, offset, ">") && --depth == 0) {
                    offset++;
                    break;
                }
                if (at(tokens, offset, ";")) return -1;
            }
        }
        return at(tokens, offset, "(") ? offset + 1 : -1;
    }

    private static boolean local(String file, String name, Map<String, String> files) {
        if (!(name.startsWith("./") || name.startsWith("../"))
                || name.contains("\\")
                || !name.matches("[A-Za-z0-9._/-]+")) return false;
        var path = Path.of(file).resolveSibling(name).normalize().toString();
        return files.containsKey(path) || files.containsKey(path + ".ts");
    }

    private record Token(String text, int offset) {
        boolean quoted() {
            return text.startsWith("'") || text.startsWith("\"");
        }
    }

    private static List<Token> tokens(String source) {
        var tokens = new ArrayList<Token>();
        var token = TOKEN.matcher(source);
        var regex = REGEX.matcher(source);
        for (int offset = 0; offset < source.length(); ) {
            boolean readsRegex = source.charAt(offset) == '/'
                    && startsValue(tokens)
                    && regex.region(offset, source.length()).lookingAt();
            var matcher = readsRegex ? regex : token.region(offset, source.length());
            if (!readsRegex && !matcher.lookingAt()) throw new IllegalStateException("No token at " + offset);
            var text = matcher.group();
            if (readsRegex || (!text.isBlank() && !text.startsWith("//") && !text.startsWith("/*")))
                tokens.add(new Token(text, offset));
            offset = matcher.end();
        }
        return tokens;
    }

    /** After a value a slash divides. Everywhere else it opens a regular expression, which can hold quotes. */
    private static boolean startsValue(List<Token> tokens) {
        if (tokens.isEmpty()) return true;
        var last = tokens.getLast().text();
        return BEFORE_A_VALUE.contains(last)
                || !(Character.isJavaIdentifierPart(last.charAt(0)) || ")]}\"'`".indexOf(last.charAt(0)) >= 0);
    }

    private static boolean at(List<Token> tokens, int offset, String... words) {
        if (offset + words.length > tokens.size()) return false;
        for (int i = 0; i < words.length; i++) {
            if (!tokens.get(offset + i).text().equals(words[i])) return false;
        }
        return true;
    }

    @SuppressWarnings("PMD.PreserveStackTrace") // The parser can quote the submitted workflow.
    private String literal(String file, String source, Token token) {
        try {
            return json.readTree(token.text()).asString();
        } catch (JacksonException invalid) {
            throw problem(file, source, token.offset(), "Use a string literal.");
        }
    }

    private static void checkSize(SortedMap<String, String> files) {
        long bytes = files.values().stream()
                .mapToLong(text -> text.getBytes(StandardCharsets.UTF_8).length)
                .sum();
        if (files.size() > MAX_FILES || bytes > PracticeFiles.MAX_BYTES)
            throw problem(
                    ENTRY,
                    "",
                    0,
                    "Keep the workflow and the files it calls within " + MAX_FILES + " files and "
                            + PracticeFiles.MAX_BYTES / 1024 + " KiB.");
    }

    static boolean isKey(@Nullable String value) {
        return value != null
                && value.length() <= DefinitionSlugs.MAX_LENGTH
                && KEY.matcher(value).matches();
    }

    static boolean storable(String text) {
        return text.chars().noneMatch(c -> Character.isISOControl(c) && c != '\n' && c != '\t' && c != '\r')
                && StandardCharsets.UTF_8.newEncoder().canEncode(text);
    }

    static String digest(SortedMap<String, String> files) {
        try {
            var sha = MessageDigest.getInstance("SHA-256");
            files.forEach((path, text) -> {
                add(sha, path);
                add(sha, text);
            });
            return HexFormat.of().formatHex(sha.digest());
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static void add(MessageDigest sha, String value) {
        var bytes = value.getBytes(StandardCharsets.UTF_8);
        sha.update((bytes.length + ":").getBytes(StandardCharsets.UTF_8));
        sha.update(bytes);
    }

    private static WorkflowFileProblem problem(String file, String source, int offset, String message) {
        return new WorkflowFileProblem(file, source, offset, message);
    }
}
