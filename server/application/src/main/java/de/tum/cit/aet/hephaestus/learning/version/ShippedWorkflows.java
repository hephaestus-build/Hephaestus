package de.tum.cit.aet.hephaestus.learning.version;

import de.tum.cit.aet.hephaestus.learning.LearningEntries;
import de.tum.cit.aet.hephaestus.learning.contract.WorkflowMetaDTO;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/** The build verified the source and executable of each package before it wrote this resource. */
public final class ShippedWorkflows {
    private static final Pattern MARK = Pattern.compile("\\{\\{(\\w+)}}");
    /** The package that asks about a practice of an admin, by the kind of work that it reviews. */
    private static final Map<String, JsonNode> FOR_PRACTICES;

    private static final JsonNode RELEASE;

    static {
        var packages = JsonNodeFactory.instance.arrayNode();
        var forPractices = new HashMap<String, JsonNode>();
        for (var item : JsonMapper.shared().readTree(read())) {
            if (item.has("item")) forPractices.put(item.required("item").asString(), item);
            else packages.add(item);
        }
        RELEASE = packages;
        FOR_PRACTICES = Map.copyOf(forPractices);
    }

    /** The Workflows that ask questions, by their key. */
    public static final Map<String, JsonNode> ASKING = RELEASE.valueStream()
            .filter(item -> item.required("files").has(WorkflowFiles.CRITERIA))
            .collect(Collectors.toUnmodifiableMap(ShippedWorkflows::key, Function.identity()));
    /** The packages of practices. */
    static final String OF_PRACTICES = ofPractices().toString();

    private static final Map<String, WorkflowFiles.Checked> PACKAGES = packages();

    private ShippedWorkflows() {}

    private static String read() {
        try {
            return new ClassPathResource("workflows/release.json").getContentAsString(StandardCharsets.UTF_8);
        } catch (IOException missing) {
            throw new IllegalStateException("The workflow release is missing.", missing);
        }
    }

    private static String key(JsonNode item) {
        return item.required("workflow").asString();
    }

    private static ArrayNode ofPractices() {
        var packages = JsonNodeFactory.instance.arrayNode();
        for (var item : RELEASE) if (!ASKING.containsKey(key(item))) packages.add(item);
        return packages;
    }

    private static Map<String, WorkflowFiles.Checked> packages() {
        var items = new HashMap<String, WorkflowFiles.Checked>();
        for (var item : RELEASE) {
            String key = key(item);
            var files = new TreeMap<String, String>();
            for (var file : ASKING.containsKey(key)
                    ? List.of(WorkflowFiles.ENTRY, WorkflowFiles.CRITERIA)
                    : List.of(WorkflowFiles.ENTRY))
                files.put(file, item.required("files").required(file).asString());
            var digest = WorkflowFiles.digest(files);
            var published = item.required("runtimePackage");
            var executable =
                    CanonicalDigest.sha256Hex(published.required("source").asString());
            if (!WorkflowFiles.isKey(key)
                    || items.containsKey(key)
                    || item.required("files").size() != files.size()
                    || !digest.equals(item.required("digest").asString())
                    || !executable.equals(item.required("executableDigest").asString())) {
                throw new IllegalStateException("The workflow release is inconsistent.");
            }
            var meta = new WorkflowMetaDTO(
                    published.required("graph").required("name").asString(),
                    List.of(),
                    published
                            .required("roles")
                            .valueStream()
                            .map(JsonNode::asString)
                            .toList());
            items.put(key, new WorkflowFiles.Checked(Collections.unmodifiableSortedMap(files), meta, digest));
        }
        items.keySet().removeAll(ASKING.keySet());
        if (!items.containsKey("default")) throw new IllegalStateException("The default workflow is missing.");
        return Map.copyOf(items);
    }

    /** The files of a Workflow that asks about one practice, and what the runtime makes of them. */
    public record ForPractice(SortedMap<String, String> files, JsonNode compiled) {}

    /**
     * The shipped package with the words of this practice, or null for a kind of work that it does not review. The
     * words of an admin are data: the page is one JSON string, and the name and the summary stay on their line.
     */
    public static @Nullable ForPractice forPractice(String itemKind, LearningEntries.Version practice) {
        var shipped = FOR_PRACTICES.get(itemKind);
        if (shipped == null) return null;
        var words = Map.of(
                "name", oneLine(practice.name()),
                "summary", oneLine(practice.summary()),
                "page",
                        JsonNodeFactory.instance
                                .stringNode(Objects.requireNonNull(practice.page()))
                                .toString(),
                "key", practice.key());
        var files = shipped.required("files");
        var criteria = JsonMapper.shared()
                .readTree(files.required(WorkflowFiles.CRITERIA).asString());
        var compiled = (ObjectNode) shipped.required("runtimePackage").deepCopy();
        ((ObjectNode) compiled.required("graph")).put("name", words.get("name"));
        return new ForPractice(
                new TreeMap<>(Map.of(
                        WorkflowFiles.ENTRY,
                        files.required(WorkflowFiles.ENTRY).asString(),
                        WorkflowFiles.CRITERIA,
                        filled(criteria, words).toString())),
                compiled);
    }

    private static String oneLine(String words) {
        return words.strip().replaceAll("\\s+", " ");
    }

    /** One pass, so that a mark inside the words of an admin stays as it is. */
    private static JsonNode filled(JsonNode template, Map<String, String> words) {
        if (template.isString()) {
            var text = MARK.matcher(template.asString())
                    .replaceAll(mark -> Matcher.quoteReplacement(Objects.requireNonNull(words.get(mark.group(1)))));
            return JsonNodeFactory.instance.stringNode(text);
        }
        if (template instanceof ArrayNode list) {
            var result = JsonNodeFactory.instance.arrayNode();
            for (var one : list) result.add(filled(one, words));
            return result;
        }
        if (template instanceof ObjectNode object) {
            var result = JsonNodeFactory.instance.objectNode();
            for (var field : object.properties()) result.set(field.getKey(), filled(field.getValue(), words));
            return result;
        }
        return template;
    }

    /** The package of each practice that has one of its own. */
    public static Map<String, Map<String, String>> bundled() {
        var result = new TreeMap<String, Map<String, String>>();
        PACKAGES.forEach((key, item) -> {
            if (!key.equals("default")) result.put(key, item.files());
        });
        return Map.copyOf(result);
    }

    static WorkflowFiles.Checked standard() {
        return Objects.requireNonNull(PACKAGES.get("default"));
    }

    static WorkflowFiles.@Nullable Checked matching(String source) {
        for (var item : PACKAGES.values()) {
            if (source.equals(item.files().get(WorkflowFiles.ENTRY))) return item;
        }
        return null;
    }
}
