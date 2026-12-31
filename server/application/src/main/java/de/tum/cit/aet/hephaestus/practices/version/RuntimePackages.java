package de.tum.cit.aet.hephaestus.practices.version;

import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import java.util.HashSet;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

@Service
@RequiredArgsConstructor
@NamedInterface(name = "version", propagate = false)
public class RuntimePackages {
    private final WorkflowVersionRepository versions;

    @NamedInterface(name = "version", propagate = false)
    public record Published(long id, String workflow, JsonNode content) {
        public ObjectNode version() {
            return JsonNodeFactory.instance
                    .objectNode()
                    .put("id", Long.toString(id))
                    .put("workflow", workflow)
                    .put(
                            "digest",
                            CanonicalDigest.sha256Hex(content.required("source").asString()));
        }
    }

    @NamedInterface(name = "version", propagate = false)
    public record Selection(Optional<Published> version, String reason) {}

    public Optional<Published> trial(long workspaceId, long practiceVersionId, String workflow, long id) {
        return versions.active(workspaceId, practiceVersionId)
                .filter(row -> workflow.equals(row.getWorkflowKey()))
                .flatMap(row -> published(workspaceId, id))
                .filter(candidate ->
                        workflow.equals(candidate.workflow()) && dependenciesMatch(workspaceId, candidate));
    }

    public Selection active(long workspaceId, long practiceVersionId) {
        var selected = versions.active(workspaceId, practiceVersionId).orElseThrow();
        var reason = selected.getBlocked();
        var id = selected.getVersionId();
        if (reason != null) return new Selection(Optional.empty(), reason);
        if (id == null) return new Selection(Optional.empty(), "UNSUPPORTED");
        return new Selection(published(workspaceId, id).filter(p -> dependenciesMatch(workspaceId, p)), "UNSUPPORTED");
    }

    // The assignment can carry version references. Never copy a child package or its source into run history.
    boolean dependenciesMatch(long workspaceId, Published root) {
        var dependencies = root.content().path("dependencies");
        if (!dependencies.isArray() || dependencies.size() > 32) return false;
        if (dependencies.isEmpty()) return true;
        var ids = new HashSet<Long>();
        var references = new HashSet<JsonNode>();
        for (var reference : dependencies) {
            long id;
            try {
                id = Long.parseLong(reference.path("id").asString(""));
            } catch (NumberFormatException invalid) {
                return false;
            }
            if (id <= 0 || id == root.id() || !ids.add(id)) return false;
            references.add(reference);
        }
        for (var child : versions.publishedIn(workspaceId, ids)) {
            if (!references.remove(child.version())) return false;
        }
        return references.isEmpty();
    }

    public Optional<Published> published(long workspaceId, long id) {
        return versions.published(workspaceId, id);
    }
}
