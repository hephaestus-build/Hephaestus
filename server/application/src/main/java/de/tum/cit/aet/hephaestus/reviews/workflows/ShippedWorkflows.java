package de.tum.cit.aet.hephaestus.reviews.workflows;

import de.tum.cit.aet.hephaestus.learning.LearningEntries;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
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

    /** The Workflows that ask questions, by their key. */
    public static final Map<String, JsonNode> ASKING;

    static {
        var forPractices = new HashMap<String, JsonNode>();
        var asking = new HashMap<String, JsonNode>();
        for (var item : JsonMapper.shared().readTree(read())) {
            if (item.has("item")) forPractices.put(item.required("item").asString(), item);
            else if (asking.put(key(item), verified(item)) != null)
                throw new IllegalStateException("The workflow release is inconsistent.");
        }
        FOR_PRACTICES = Map.copyOf(forPractices);
        ASKING = Map.copyOf(asking);
    }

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

    /** Refuses a release whose files or executables are not the ones that the build verified. */
    private static JsonNode verified(JsonNode item) {
        var files = new TreeMap<String, String>();
        item.required("files")
                .properties()
                .forEach(file -> files.put(file.getKey(), file.getValue().asString()));
        var source = item.required("runtimePackage").required("source").asString();
        if (!WorkflowFiles.isKey(key(item))
                || !files.keySet().equals(Set.of(WorkflowFiles.ENTRY, WorkflowFiles.CRITERIA))
                || !WorkflowFiles.digest(files).equals(item.required("digest").asString())
                || !CanonicalDigest.sha256Hex(source)
                        .equals(item.required("executableDigest").asString()))
            throw new IllegalStateException("The workflow release is inconsistent.");
        return item;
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
}
