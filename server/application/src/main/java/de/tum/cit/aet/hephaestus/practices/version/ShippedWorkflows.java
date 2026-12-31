package de.tum.cit.aet.hephaestus.practices.version;

import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.practices.contract.WorkflowMetaDTO;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import org.jspecify.annotations.Nullable;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The build verified the source and executable of each package before it wrote this resource. */
public final class ShippedWorkflows {
    static final String RELEASE = read();
    private static final Map<String, WorkflowFiles.Checked> PACKAGES = packages();

    private ShippedWorkflows() {}

    private static String read() {
        try {
            return new ClassPathResource("workflows/release.json").getContentAsString(StandardCharsets.UTF_8);
        } catch (IOException missing) {
            throw new IllegalStateException("The workflow release is missing.", missing);
        }
    }

    private static Map<String, WorkflowFiles.Checked> packages() {
        var items = new HashMap<String, WorkflowFiles.Checked>();
        var release = JsonMapper.builder().build().readTree(RELEASE);
        for (var item : release) {
            String key = item.required("workflow").asString();
            var files = new TreeMap<String, String>();
            files.put(
                    WorkflowFiles.ENTRY,
                    item.required("files").required(WorkflowFiles.ENTRY).asString());
            var digest = WorkflowFiles.digest(files);
            var published = item.required("runtimePackage");
            var executable =
                    CanonicalDigest.sha256Hex(published.required("source").asString());
            if (!WorkflowFiles.isKey(key)
                    || items.containsKey(key)
                    || item.required("files").size() != 1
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
        if (!items.containsKey("default")) throw new IllegalStateException("The default workflow is missing.");
        return Map.copyOf(items);
    }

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
