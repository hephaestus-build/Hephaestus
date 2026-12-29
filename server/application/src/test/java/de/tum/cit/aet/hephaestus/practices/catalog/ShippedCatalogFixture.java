package de.tum.cit.aet.hephaestus.practices.catalog;

import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.practices.files.ShippedPractices;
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
}
