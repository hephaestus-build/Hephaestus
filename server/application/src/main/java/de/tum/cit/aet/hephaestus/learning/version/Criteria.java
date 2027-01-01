package de.tum.cit.aet.hephaestus.learning.version;

import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/** The questions that a Workflow version answers. The caller has bound the workspace. */
@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
@NamedInterface(name = "version", propagate = false)
public class Criteria {
    private final CriterionRepository rows;
    private final WorkflowVersionRepository workflows;

    /**
     * @param reads what the Workflow needs, in the words of its file
     * @param all in the order of the file
     */
    @NamedInterface(name = "version", propagate = false)
    public record Questions(JsonNode reads, List<Criterion> all) {
        public Questions {
            all = List.copyOf(all);
        }
    }

    /**
     * @param words the criterion in the words of its file, without its basis
     * @param basis the words by whose right it asks. The list is empty when every source is gone
     * @param practices the practices that it rests on or about which its answers say something
     */
    @NamedInterface(name = "version", propagate = false)
    public record Criterion(long id, long versionId, JsonNode words, JsonNode basis, Set<Long> practices) {
        public Criterion {
            practices = Set.copyOf(practices);
        }

        public String key() {
            return words.required("key").asString();
        }

        /** The place of an option in their order, or -1. */
        public int position(String option) {
            return options(words).indexOf(option);
        }
    }

    private static List<String> options(JsonNode words) {
        return words.path("options")
                .valueStream()
                .map(one -> one.required("key").asString())
                .toList();
    }

    /** What a run of this Workflow version answers, or empty when it declares no criteria. */
    public Optional<Questions> of(long workspace, long workflowVersion) {
        var stored = rows.of(workspace, workflowVersion);
        if (stored.isEmpty()) return Optional.empty();
        var file = rows.declared(workspace, workflowVersion);
        if (file == null) throw new IllegalStateException("A workflow version lost the file of its criteria.");
        return Optional.of(new Questions(
                file.required("reads"),
                stored.stream()
                        .map(one -> new Criterion(
                                one.criterionId(), one.versionId(), one.words(), one.basis(), one.practices()))
                        .toList()));
    }

    /**
     * Gives a new Workflow version its criteria. A criterion gets a new version only when its words, its basis or its
     * related practices changed, so a better method keeps the earlier answers comparable. Another subject, another
     * person who is responsible or other possible answers make it another question, whose answers never compare with
     * the earlier ones. The caller holds the catalog lock.
     */
    public void publish(long workspace, String workflow, long workflowVersion) {
        var file = rows.declared(workspace, workflowVersion);
        if (file == null || !rows.of(workspace, workflowVersion).isEmpty()) return;
        var newest = rows.newest(workspace, workflow).stream()
                .collect(Collectors.toMap(one -> one.words().required("key").asString(), Function.identity()));
        var declared = file.required("criteria").valueStream().toList();
        var practices = practices(workspace, declared);
        // A question belongs to the Workflow and not to one version of it.
        workflows.addHead(workspace, workflow);
        var links = new ArrayList<CriterionRepository.Link>();
        for (var one : declared) {
            var words = (ObjectNode) one.deepCopy();
            var basis = sources(words.remove("basis"), practices);
            var learning = Stream.ofNullable(words.remove("learning"))
                    .flatMap(JsonNode::valueStream)
                    .map(slug -> named(practices, slug).id())
                    .collect(Collectors.toSet());
            var key = words.required("key").asString();
            var before = newest.get(key);
            if (before != null && !comparable(words, before.words())) before = null;
            if (before != null
                    && words.equals(before.words())
                    && basis.equals(before.sources())
                    && learning.equals(before.learning())) {
                links.add(new CriterionRepository.Link(key, before.criterionId(), before.versionId()));
                continue;
            }
            long criterion = before != null ? before.criterionId() : rows.add(workspace, workflow, words);
            links.add(new CriterionRepository.Link(
                    key, criterion, rows.version(workspace, criterion, words, basis, learning)));
        }
        rows.link(workspace, workflow, workflowVersion, links);
    }

    /** Ends every criterion of the workspace. Its Reviews are gone, and its practices still exist. */
    public void deleteAll(long workspace) {
        rows.deleteAll(workspace);
    }

    private Map<String, CriterionRepository.Practice> practices(long workspace, List<JsonNode> declared) {
        var slugs = declared.stream()
                .flatMap(one -> Stream.concat(
                        one.path("basis").valueStream().map(basis -> basis.path("practice")),
                        one.path("learning").valueStream()))
                .filter(JsonNode::isString)
                .map(JsonNode::asString)
                .collect(Collectors.toSet());
        return rows.practices(workspace, slugs);
    }

    private static CriterionRepository.Practice named(
            Map<String, CriterionRepository.Practice> practices, JsonNode slug) {
        var practice = practices.get(slug.asString());
        if (practice == null)
            throw new InvalidInputException("Add the practice " + slug.asString() + " to this workspace first.");
        return practice;
    }

    /** The basis as its rows. Absent for a question that the work itself states. */
    private static JsonNode sources(@Nullable JsonNode declared, Map<String, CriterionRepository.Practice> practices) {
        var sources = JsonNodeFactory.instance.arrayNode();
        if (declared == null) return sources;
        for (var one : declared) {
            // A rule has to be found again in its document, and no reading gives the digest of a document here yet.
            if (!one.has("practice"))
                throw new InvalidInputException("Name a practice. A document cannot be the basis of a question yet.");
            sources.addObject()
                    .put(
                            "practice",
                            String.valueOf(
                                    named(practices, one.required("practice")).versionId()));
        }
        return sources;
    }

    /** Whether both ask the same about the same people with the same possible answers. */
    private static boolean comparable(JsonNode one, JsonNode other) {
        return Stream.of("subject", "requirement", "responsible", "form", "unit")
                        .allMatch(name -> one.path(name).equals(other.path(name)))
                && options(one).equals(options(other));
    }
}
