package de.tum.cit.aet.hephaestus.reviews.workflows;

import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import java.util.Collection;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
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
@NamedInterface(name = "workflows", propagate = false)
public class RuntimePackages {
    private final WorkflowVersionRepository versions;

    @NamedInterface(name = "workflows", propagate = false)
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

    @NamedInterface(name = "workflows", propagate = false)
    public record Selection(Optional<Published> version, String reason) {}

    /** The version {@code id} of this Workflow, if it can run and asks about the practice of the Learning version. */
    public Optional<Published> trial(long workspaceId, long learningVersionId, String workflow, long id) {
        return runnable(workspaceId, id)
                .filter(candidate -> workflow.equals(candidate.workflow())
                        && versions.asksAbout(workspaceId, id, learningVersionId));
    }

    /** The package in use that asks about each Learning version. A version that no Workflow asks about has no package. */
    public Map<Long, Selection> active(long workspaceId, Collection<Long> learningVersionIds) {
        if (learningVersionIds.isEmpty()) return Map.of();
        var asked = versions.active(workspaceId, learningVersionIds).stream()
                .collect(Collectors.toMap(
                        WorkflowVersionRepository.Selection::getLearningVersionId,
                        WorkflowVersionRepository.Selection::getVersionId));
        // Many practices share one package, so each package is read once.
        var usable = asked.isEmpty()
                ? Map.<Long, Published>of()
                : versions.publishedIn(workspaceId, Set.copyOf(asked.values())).stream()
                        .filter(p -> dependenciesMatch(workspaceId, p))
                        .collect(Collectors.toMap(Published::id, Function.identity()));
        return learningVersionIds.stream()
                .distinct()
                .collect(Collectors.toMap(
                        Function.identity(),
                        id -> new Selection(Optional.ofNullable(asked.get(id)).map(usable::get), "UNSUPPORTED")));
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

    /** The package of a version that can run now, with each version that it calls. */
    public Optional<Published> runnable(long workspaceId, long id) {
        return published(workspaceId, id).filter(one -> dependenciesMatch(workspaceId, one));
    }

    public Optional<Published> published(long workspaceId, long id) {
        return versions.published(workspaceId, id);
    }
}
