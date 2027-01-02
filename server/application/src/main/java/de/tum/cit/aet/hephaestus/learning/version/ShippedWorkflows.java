package de.tum.cit.aet.hephaestus.learning.version;

import de.tum.cit.aet.hephaestus.learning.contract.WorkflowMetaDTO;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;

/** The build verified the source and executable of each package before it wrote this resource. */
public final class ShippedWorkflows {
    private static final JsonNode RELEASE = JsonMapper.shared().readTree(read());
    /** The Workflows that ask questions, by their key. */
    static final Map<String, JsonNode> ASKING = RELEASE.valueStream()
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
