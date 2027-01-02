package de.tum.cit.aet.hephaestus.reviews.workflows;

import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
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
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/** The questions that a Workflow version answers. The caller has bound the workspace. */
@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
@NamedInterface(name = "workflows", propagate = false)
public class Criteria {
    private final CriterionRepository rows;
    private final WorkflowVersionRepository workflows;
    private final JsonMapper json;

    /**
     * @param reads what the Workflow needs, in the words of its file
     * @param all in the order of the file
     */
    @NamedInterface(name = "workflows", propagate = false)
    public record Questions(JsonNode reads, List<Criterion> all) {
        public Questions {
            all = List.copyOf(all);
        }
    }

    /**
     * @param words the criterion in the words of its file, without its basis
     * @param basis the words by whose right it asks. The list is empty when every source is gone
     */
    @NamedInterface(name = "workflows", propagate = false)
    public record Criterion(long id, long versionId, JsonNode words, JsonNode basis) {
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
                        .map(one -> new Criterion(one.criterionId(), one.versionId(), one.words(), one.basis()))
                        .toList()));
    }

    /**
     * The identity of a version with these files: the same files ask something else when a practice that they name has
     * other words.
     */
    String digest(long workspace, Map<String, String> files) {
        var named = new TreeMap<String, Long>();
        var file = files.get(WorkflowFiles.CRITERIA);
        if (file != null)
            rows.entries(
                            workspace,
                            keys(json.readTree(file)
                                    .path("criteria")
                                    .valueStream()
                                    .toList()))
                    .forEach((key, entry) -> {
                        if (entry.versionId() != null) named.put(key, entry.versionId());
                    });
        return WorkflowFiles.digest(new TreeMap<>(files), named);
    }

    /** Whether the workspace uses every entry that this file names. */
    public boolean canAsk(long workspace, String file) {
        var declared = json.readTree(file).required("criteria").valueStream().toList();
        var here = rows.entries(workspace, keys(declared));
        return keys(declared).stream()
                .map(here::get)
                .allMatch(entry -> entry != null && entry.versionId() != null && !entry.archived());
    }

    /**
     * Gives a new Workflow version its criteria. A criterion gets a new version only when its words, its basis or its
     * related learning changed, so a better method keeps the earlier answers comparable. Another subject, another
     * person who is responsible or other possible answers make it another question, whose answers never compare with
     * the earlier ones. The caller holds the catalog lock.
     */
    public void publish(long workspace, String workflow, long workflowVersion) {
        var file = rows.declared(workspace, workflowVersion);
        if (file == null || !rows.of(workspace, workflowVersion).isEmpty()) return;
        var newest = rows.newest(workspace, workflow).stream()
                .collect(Collectors.toMap(one -> one.words().required("key").asString(), Function.identity()));
        var declared = file.required("criteria").valueStream().toList();
        var entries = rows.entries(workspace, keys(declared));
        // A question belongs to the Workflow and not to one version of it.
        workflows.addHead(workspace, workflow);
        var links = new ArrayList<CriterionRepository.Link>();
        for (var one : declared) {
            var words = (ObjectNode) one.deepCopy();
            var key = words.required("key").asString();
            var before = newest.get(key);
            if (before != null && !comparable(words, before.words())) before = null;
            var named = new Named(entries, before == null ? Set.of() : before.entries());
            var basis = sources(words.remove("basis"), named);
            var learning = Stream.ofNullable(words.remove("learning"))
                    .flatMap(JsonNode::valueStream)
                    .map(entry -> named.get(entry).versionId())
                    .collect(Collectors.toSet());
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

    private static Set<String> keys(List<JsonNode> declared) {
        return declared.stream()
                .flatMap(one -> Stream.concat(
                        one.path("basis").valueStream().map(basis -> basis.path("practice")),
                        one.path("learning").valueStream()))
                .filter(JsonNode::isString)
                .map(JsonNode::asString)
                .collect(Collectors.toSet());
    }

    /** @param before the entries that the question named so far. It keeps them when an admin archives them */
    private record Named(Map<String, CriterionRepository.Entry> entries, Set<Long> before) {
        CriterionRepository.Entry get(JsonNode key) {
            var entry = entries.get(key.asString());
            if (entry == null || entry.versionId() == null)
                throw new InvalidInputException(
                        "This workspace has no published Learning entry " + key.asString() + ".");
            if (entry.archived() && !before.contains(entry.id()))
                throw new InvalidInputException(
                        key.asString() + " is archived. Use it again first, or name another one.");
            return entry;
        }
    }

    /** The basis as its rows. Absent for a question that the work itself states. */
    private static JsonNode sources(@Nullable JsonNode declared, Named named) {
        var sources = JsonNodeFactory.instance.arrayNode();
        if (declared == null) return sources;
        for (var one : declared) {
            // A rule has to be found again in its document, and no reading gives the digest of a document here yet.
            if (!one.has("practice"))
                throw new InvalidInputException("Name a practice. A document cannot be the basis of a question yet.");
            var key = one.required("practice");
            var entry = named.get(key);
            if (!entry.type().equals("PRACTICE"))
                throw new InvalidInputException(key.asString() + " is not a practice.");
            sources.addObject().put("practice", String.valueOf(entry.versionId()));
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
