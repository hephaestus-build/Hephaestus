package de.tum.cit.aet.hephaestus.practices.version;

import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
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

    public Selection active(long workspaceId, long practiceVersionId) {
        var selected = versions.active(workspaceId, practiceVersionId).orElseThrow();
        var reason = selected.getBlocked();
        var id = selected.getVersionId();
        if (reason != null) return new Selection(Optional.empty(), reason);
        return new Selection(id == null ? Optional.empty() : published(workspaceId, id), "UNSUPPORTED");
    }

    public Optional<Published> published(long workspaceId, long id) {
        return versions.published(workspaceId, id);
    }
}
