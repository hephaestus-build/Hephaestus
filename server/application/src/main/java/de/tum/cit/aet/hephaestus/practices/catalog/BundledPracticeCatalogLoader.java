package de.tum.cit.aet.hephaestus.practices.catalog;

import de.tum.cit.aet.hephaestus.practices.files.ShippedPractices;
import de.tum.cit.aet.hephaestus.practices.practice.GroupDefinition;
import de.tum.cit.aet.hephaestus.practices.version.BundledWorkflowCheck;
import de.tum.cit.aet.hephaestus.practices.version.CatalogPracticeDocument;
import de.tum.cit.aet.hephaestus.practices.version.FolderWorkflow;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinitionValidator;
import de.tum.cit.aet.hephaestus.practices.version.PracticeFiles;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Component
public class BundledPracticeCatalogLoader {
    private final BundledPracticeCatalog catalog;
    private final JsonNode index = ShippedPractices.index();

    public BundledPracticeCatalogLoader(JsonMapper mapper, PracticeDefinitionValidator validator) {
        var workflows = ShippedPractices.workflows();
        catalog = load(new PracticeFiles(mapper, validator), index, ShippedPractices.folders(), workflows);
        checkWorkflows(catalog, new BundledWorkflowCheck(mapper), workflows);
    }

    static void checkWorkflows(
            BundledPracticeCatalog catalog, BundledWorkflowCheck check, Map<String, Map<String, String>> workflows) {
        var remaining = new HashSet<>(workflows.keySet());
        for (var entry : catalog.practices()) {
            var slug = entry.slug();
            if (!remaining.remove(slug)) continue;
            try {
                check.check(slug, entry.definition(), workflows.getOrDefault(slug, Map.of()));
            } catch (IllegalArgumentException failure) {
                throw new IllegalArgumentException("workflows/bundled/" + slug + ": " + failure.getMessage(), failure);
            }
        }
        if (!remaining.isEmpty()) throw new IllegalArgumentException("Unexpected bundled workflows: " + remaining);
    }

    static BundledPracticeCatalog load(
            PracticeFiles reader,
            JsonNode root,
            Map<String, Map<String, String>> folders,
            Map<String, Map<String, String>> workflows) {
        var remaining = new HashSet<>(folders.keySet());
        var groups = new ArrayList<BundledPracticeCatalog.BundledEntry<GroupDefinition>>();
        var practices = new ArrayList<BundledPracticeCatalog.BundledEntry<CatalogPracticeDocument>>();
        var groupSlugs = new HashSet<String>();
        var slugs = new HashSet<String>();
        if (!root.path("groups").isArray())
            throw new IllegalArgumentException("practices/catalog.yaml: The bundled catalog needs groups.");
        int groupPosition = 0;
        for (JsonNode group : root.path("groups")) {
            String groupSlug = required(group, "slug");
            if (!groupSlugs.add(groupSlug))
                throw new IllegalArgumentException("practices/catalog.yaml: Duplicate catalog group slug.");
            var groupDefinition = new GroupDefinition(
                    required(group, "name"),
                    optional(group, "description"),
                    optional(group, "icon"),
                    optional(group, "color"));
            groups.add(new BundledPracticeCatalog.BundledEntry<>(groupSlug, groupDefinition, groupPosition++));
            if (!group.path("practices").isArray())
                throw new IllegalArgumentException("practices/catalog.yaml: A catalog group needs practices.");
            int position = 0;
            for (JsonNode practice : group.path("practices")) {
                String slug = required(practice, "slug");
                if (!slugs.add(slug))
                    throw new IllegalArgumentException("practices/catalog.yaml: Duplicate catalog practice slug.");
                var path = groupSlug + "/" + slug;
                remaining.remove(path);
                var result = reader.read(slug, folders.getOrDefault(path, Map.of()));
                var document = result.document();
                if (document == null) {
                    var problem = result.problems().getFirst();
                    throw new IllegalArgumentException("practices/" + path + "/" + problem.file()
                            + (problem.line() == null ? "" : ":" + problem.line()) + ": " + problem.message());
                }
                if (!groupSlug.equals(document.groupSlug()))
                    throw new IllegalArgumentException("practices/" + path + "/practice.md: wrong group");
                var workflow = workflows.get(slug);
                if (workflow != null)
                    document = new CatalogPracticeDocument(
                            document.kind(),
                            document.groupSlug(),
                            document.definition(),
                            new FolderWorkflow(slug, slug, workflow));
                practices.add(new BundledPracticeCatalog.BundledEntry<>(slug, document, position++));
            }
        }
        if (!remaining.isEmpty())
            throw new IllegalArgumentException("Unlisted practice folders in practices/catalog.yaml: " + remaining);
        return new BundledPracticeCatalog(groups, practices);
    }

    public JsonNode index() {
        return index.deepCopy();
    }

    public BundledPracticeCatalog catalog() {
        return catalog;
    }

    private static String required(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || !value.isString() || value.asString().isBlank()) {
            throw new IllegalArgumentException(
                    "practices/catalog.yaml: The catalog needs a text value for " + field + ".");
        }
        return value.asString();
    }

    private static @Nullable String optional(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return value == null || value.isNull() ? null : required(node, field);
    }
}
