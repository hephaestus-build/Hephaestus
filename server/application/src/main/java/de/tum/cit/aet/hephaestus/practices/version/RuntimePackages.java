package de.tum.cit.aet.hephaestus.practices.version;

import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;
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
        return versions.active(workspaceId, List.of(practiceVersionId)).stream()
                .findFirst()
                .filter(row -> workflow.equals(row.getWorkflowKey()))
                .flatMap(row -> published(workspaceId, id))
                .filter(candidate ->
                        workflow.equals(candidate.workflow()) && dependenciesMatch(workspaceId, candidate));
    }

    /** The selection of each practice version, by its ID. Practices that share a package read it once. */
    public Map<Long, Selection> active(long workspaceId, Collection<Long> practiceVersionIds) {
        if (practiceVersionIds.isEmpty()) return Map.of();
        var selected = versions.active(workspaceId, practiceVersionIds);
        var ids = selected.stream()
                .filter(row -> row.getBlocked() == null)
                .map(WorkflowVersionRepository.Selection::getVersionId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        var usable = ids.isEmpty()
                ? Map.<Long, Published>of()
                : versions.publishedIn(workspaceId, ids).stream()
                        .filter(root -> dependenciesMatch(workspaceId, root))
                        .collect(Collectors.toMap(Published::id, Function.identity()));
        var answer = new HashMap<Long, Selection>();
        for (var row : selected) {
            var reason = row.getBlocked();
            var id = row.getVersionId();
            answer.put(
                    row.getPracticeVersionId(),
                    new Selection(
                            reason != null || id == null ? Optional.empty() : Optional.ofNullable(usable.get(id)),
                            reason != null ? reason : "UNSUPPORTED"));
        }
        return answer;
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
