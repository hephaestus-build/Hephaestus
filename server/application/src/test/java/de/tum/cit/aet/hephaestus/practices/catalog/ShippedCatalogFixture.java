package de.tum.cit.aet.hephaestus.practices.catalog;

import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.practices.files.ShippedPractices;
import de.tum.cit.aet.hephaestus.practices.version.CatalogPracticeDocument;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinitionValidator;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

public final class ShippedCatalogFixture {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    public static final BundledPracticeCatalogLoader LOADER =
            new BundledPracticeCatalogLoader(JSON, mock(PracticeDefinitionValidator.class));

    private ShippedCatalogFixture() {}

    public static JsonNode tree() {
        var index = ShippedPractices.index();
        var entries = LOADER.catalog().practices().iterator();
        for (var group : index.path("groups")) {
            for (var practice : group.path("practices")) {
                var document = entries.next().definition();
                var item = (ObjectNode) practice;
                item.put("kind", document.kind().value());
                item.set("definition", JSON.valueToTree(document.definition()));
            }
        }
        return index;
    }

    public static CatalogPracticeDocument sized(JsonMapper json, int bytes) {
        var document = LOADER.catalog().practices().getFirst().definition();
        ObjectNode tree = json.valueToTree(document.definition());
        ((ObjectNode) tree.get("reads")).put("contract", "3.2.0");
        var clauses = tree.putObject("appliesWhen").put("otherwise", "No match").putArray("anyOf");
        for (int i = 0; i < 47; i++) {
            var values = clauses.addObject().putArray("diffContains");
            for (int k = 0; k < 100; k++) values.add("a".repeat(195) + (10000 + i * 100 + k));
        }
        tree.put("criteria", "Check the \"Änderung\".\n".repeat(1000));
        tree.put("script", "//");
        int padding = bytes - json.writeValueAsBytes(tree).length;
        tree.put("script", "//" + "a".repeat(padding));
        return new CatalogPracticeDocument(
                document.kind(), document.groupSlug(), json.treeToValue(tree, PracticeDefinition.class));
    }
}
