package de.tum.cit.aet.hephaestus.integration.figma.adapter;

import static de.tum.cit.aet.hephaestus.integration.figma.adapter.FigmaSubtreeFilter.filter;
import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.integration.figma.adapter.FigmaSubtreeFilter.Kept;
import de.tum.cit.aet.hephaestus.integration.figma.adapter.FigmaSubtreeFilter.Limitation;
import de.tum.cit.aet.hephaestus.integration.figma.adapter.FigmaSubtreeFilter.Reason;
import de.tum.cit.aet.hephaestus.integration.figma.adapter.FigmaSubtreeFilter.Refused;
import de.tum.cit.aet.hephaestus.integration.figma.client.FigmaClient;
import java.io.IOException;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Tag("unit")
class FigmaSubtreeFilterTest {
    private static final JsonMapper JSON = new JsonMapper();
    private static final String MARKER = "LEAK-MARKER-7";

    private static FigmaClient.Nodes fixture(String name) throws IOException {
        var node = JSON.readTree(new ClassPathResource("figma/" + name + ".json").getContentAsByteArray())
                .path("nodes")
                .path("0:1");
        return new FigmaClient.Nodes(Map.of(
                "0:1",
                new FigmaClient.Node(
                        node.path("document"),
                        node.path("components"),
                        node.path("styles"),
                        Set.copyOf(node.path("componentSets").propertyNames()))));
    }

    private static FigmaClient.Node node(JsonNode document) {
        return new FigmaClient.Node(document, JSON.createObjectNode(), JSON.createObjectNode(), Set.of());
    }

    private static FigmaClient.Nodes page(String children) {
        return new FigmaClient.Nodes(Map.of("0:1", node(JSON.readTree("""
                {"id":"0:1","type":"CANVAS","children":[%s]}
                """.formatted(children)))));
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void shouldKeepOnlyTheFrameAndItsOverridesWhenAnotherTeamOwnsTheMainComponent(CapturedOutput logs)
            throws IOException {
        var raw = fixture("shared-design");
        var before = JSON.writeValueAsString(raw);
        assertThat(before.split(MARKER, -1)).hasSize(3);

        var kept = (Kept) filter(raw, "2:1");
        assertThat(JSON.writeValueAsString(kept)).doesNotContain(MARKER, "Private", "Other team", "Other button");
        assertThat(kept.document().path("id").asString()).isEqualTo("2:1");
        var instance = kept.document().path("children").path(0);
        assertThat(instance.path("componentId").asString()).isEqualTo("3:2");
        assertThat(instance.at("/overrides/0/overriddenFields/0").asString()).isEqualTo("characters");
        assertThat(instance.has("componentProperties")).isFalse();
        assertThat(instance.at("/children/0/characters").asString()).isEqualTo("Book");
        assertThat(kept.document().at("/children/1/children/0/name").asString()).isEqualTo("Local button");
        assertThat(kept.limitations())
                .containsExactlyInAnyOrder(
                        Limitation.EXTERNAL_COMPONENT, Limitation.EXTERNAL_COMPONENT_SET, Limitation.EXTERNAL_STYLE);
        assertThat(JSON.writeValueAsString(raw)).isEqualTo(before);
        assertThat(kept.toString()).doesNotContain("Book", "Screen flow");
        assertThat(logs).doesNotContain(MARKER, "Book", "Screen flow");
    }

    @Test
    void shouldExcludeHiddenLayerTextEvenWhenTheInstanceRepeatsItInAProperty() {
        var raw = page("""
                {"id":"2:1","type":"FRAME","children":[
                  {"id":"2:2","type":"INSTANCE","componentId":"3:2",
                   "componentProperties":{
                     "Show helper#1:0":{"type":"BOOLEAN","value":false},
                     "Helper#1:1":{"type":"TEXT","value":"LEAK-MARKER-7"}},
                   "children":[{"id":"I2:2;3:3","type":"TEXT","visible":false,"characters":"LEAK-MARKER-7",
                     "componentPropertyReferences":{"visible":"Show helper#1:0","characters":"Helper#1:1"}}]}]}
                """);
        assertThat(JSON.writeValueAsString(raw).split(MARKER, -1)).hasSize(3);
        var kept = (Kept) filter(raw, "2:1");
        assertThat(kept.limitations()).containsExactly(Limitation.HIDDEN);
        assertThat(JSON.writeValueAsString(kept)).doesNotContain(MARKER, "componentProperties", "Helper#1:1");
    }

    @Test
    void shouldExcludePropertyNamesAndVariantValuesFromAnOutsideComponentSet() {
        var raw = page("""
                {"id":"2:1","type":"FRAME","children":[
                  {"id":"2:2","type":"INSTANCE","componentId":"3:2","componentProperties":{
                    "LEAK-MARKER-7#3:3":{"type":"BOOLEAN","value":true},
                    "LEAK-MARKER-7":{"type":"VARIANT","value":"LEAK-MARKER-7"}}}]},
                {"id":"3:1","type":"COMPONENT_SET","children":[{"id":"3:2","type":"COMPONENT"}]}
                """);
        assertThat(JSON.writeValueAsString(raw).split(MARKER, -1)).hasSize(4);
        var kept = (Kept) filter(raw, "2:1");
        assertThat(JSON.writeValueAsString(kept)).doesNotContain(MARKER, "componentProperties");
        assertThat(kept.limitations())
                .containsExactly(Limitation.EXTERNAL_COMPONENT, Limitation.EXTERNAL_COMPONENT_SET);
    }

    @Test
    void shouldKeepInheritedTextThatRendersInsideTheLinkedFrameWithoutAnOverride() {
        var raw = page("""
                {"id":"1","type":"FRAME","children":[
                  {"id":"2","type":"INSTANCE","componentId":"3","children":[
                    {"id":"I2;4","type":"TEXT","characters":"Reserve"}]},
                  {"id":"5","type":"INSTANCE","componentId":"3"},
                  {"id":"6","type":"INSTANCE","componentId":"7","visible":false}]},
                {"id":"3","type":"COMPONENT","children":[{"id":"4","type":"TEXT","characters":"Reserve"}]},
                {"id":"7","type":"COMPONENT","name":"Hidden use"},
                {"id":"8","type":"COMPONENT_SET","children":[{"id":"9","type":"COMPONENT","name":"Unused"}]}
                """);
        var kept = (Kept) filter(raw, "1");
        assertThat(kept.document().at("/children/0/children/0/characters").asString())
                .isEqualTo("Reserve");
        assertThat(kept.limitations()).containsExactly(Limitation.HIDDEN, Limitation.EXTERNAL_COMPONENT);
    }

    @Test
    void shouldKeepVisibleStickiesInOrderWithoutHiddenBranchesOrSiblingSections() throws IOException {
        var kept = (Kept) filter(fixture("shared-board"), "1:1");
        assertThat(JSON.writeValueAsString(kept)).doesNotContain(MARKER);
        assertThat(kept.document().path("children").size()).isEqualTo(2);
        assertThat(kept.document().at("/children/0/characters").asString()).isEqualTo("Try this");
        assertThat(kept.document().at("/children/0/absoluteBoundingBox/width").asInt())
                .isEqualTo(3);
        assertThat(kept.document().at("/children/1/characters").asString()).isEqualTo("Next");
        assertThat(kept.limitations()).containsExactly(Limitation.HIDDEN, Limitation.HIDDEN);
    }

    @Test
    void shouldCountEachExplicitlyHiddenNodeEvenUnderAHiddenParent() {
        var kept = (Kept) filter(page("""
                {"id":"1","type":"GROUP","visible":false,"children":[
                  {"id":"2","type":"TEXT","visible":false,"characters":"LEAK-MARKER-7"}]}
                """), "0:1");
        assertThat(kept.limitations()).containsExactly(Limitation.HIDDEN, Limitation.HIDDEN);
        assertThat(JSON.writeValueAsString(kept)).doesNotContain(MARKER);
    }

    @Test
    void shouldRefuseOverlappingRepliesWhenBothContainTheLink() {
        var frame = JSON.readTree("""
                {"id":"1","type":"FRAME","children":[]}
                """);
        var page = JSON.readTree("""
                {"id":"0:1","type":"CANVAS","children":[{"id":"1","type":"FRAME","children":[]}]}
                """);
        var reply = new FigmaClient.Nodes(Map.of("0:1", node(page), "1", node(frame)));
        assertThat(filter(reply, "1")).isEqualTo(new Refused(Reason.DUPLICATE));
    }

    @Test
    void shouldKeepAPageAndExcludeTheContentsOfACollapsedSection() {
        var kept = (Kept) filter(page("""
                {"id":"1","type":"SECTION","sectionContentsHidden":true,"children":[
                  {"id":"2","type":"STICKY","characters":"LEAK-MARKER-7"}]}
                """), "0:1");
        assertThat(kept.document().at("/children/0/id").asString()).isEqualTo("1");
        assertThat(JSON.writeValueAsString(kept)).doesNotContain(MARKER);
        assertThat(kept.limitations()).containsExactly(Limitation.HIDDEN);
    }

    @Test
    void shouldCountOnlyReferencedDefinitionsInDetachedMetadata() {
        var root = JSON.readTree("""
                {"id":"1","type":"FRAME","children":[{"id":"2","type":"INSTANCE","componentId":"3",
                  "mainComponent":{"characters":"LEAK-MARKER-7"},"pluginData":{"note":"LEAK-MARKER-7"}}]}
                """);
        var data = new FigmaClient.Node(root, JSON.readTree("""
                {"3":{"description":"LEAK-MARKER-7","componentSetId":"5"},"4":{"name":"LEAK-MARKER-7","componentSetId":"6"}}
                """), JSON.readTree("{\"7\":{}}"), Set.of("5", "6"));
        var kept = (Kept) filter(new FigmaClient.Nodes(Map.of("1", data)), "1");
        assertThat(kept.limitations())
                .containsExactlyInAnyOrder(Limitation.EXTERNAL_COMPONENT, Limitation.EXTERNAL_COMPONENT_SET);
        assertThat(JSON.writeValueAsString(kept)).doesNotContain(MARKER);
    }

    @Test
    void shouldRefuseAMissingLinkEvenWhenItsIdOccursInMetadata() throws IOException {
        assertThat(filter(fixture("shared-design"), "4:1")).isEqualTo(new Refused(Reason.MISSING));
    }

    @Test
    void shouldRefuseDuplicateLinksIncludingASecondMatchUnderAHiddenAncestor() {
        var reply = page("""
                {"id":"1","type":"SECTION"},{"id":"2","type":"GROUP","visible":false,
                  "children":[{"id":"1","type":"SECTION"}]}
                """);
        assertThat(filter(reply, "1")).isEqualTo(new Refused(Reason.DUPLICATE));
    }

    @Test
    void shouldRefuseWhenTheResponseKeyAndDocumentDisagree() {
        var reply = new FigmaClient.Nodes(Map.of("1", node(JSON.readTree("""
                {"id":"2","type":"FRAME","children":[{"id":"1","type":"FRAME"}]}
                """))));
        assertThat(filter(reply, "1")).isEqualTo(new Refused(Reason.AMBIGUOUS_ROOT));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "\"children\":{}",
                "\"visible\":\"false\"",
                "\"children\":[{},{}]",
                "\"children\":[{\"id\":\"2\",\"type\":\"TEXT\"},{\"id\":\"2\",\"type\":\"TEXT\"}]"
            })
    void shouldRefuseUnverifiableSubtrees(String fields) {
        assertThat(filter(page("{\"id\":\"1\",\"type\":\"SECTION\"," + fields + "}"), "1"))
                .isEqualTo(new Refused(Reason.AMBIGUOUS_ROOT));
    }

    @Test
    void shouldRefuseAnUnsupportedRootType() {
        assertThat(filter(page("{\"id\":\"1\",\"type\":\"COMPONENT\"}"), "1"))
                .isEqualTo(new Refused(Reason.UNSUPPORTED_ROOT));
    }

    @Test
    void shouldRefuseAHiddenRoot() {
        assertThat(filter(page("{\"id\":\"1\",\"type\":\"FRAME\",\"visible\":false}"), "1"))
                .isEqualTo(new Refused(Reason.HIDDEN_ROOT));
    }

    @Test
    void shouldRefuseAVisibleRootUnderAHiddenAncestor() {
        var reply = page("""
                {"id":"1","type":"SECTION","visible":false,"children":[{"id":"2","type":"FRAME"}]}
                """);
        assertThat(filter(reply, "2")).isEqualTo(new Refused(Reason.HIDDEN_ANCESTOR));
    }
}
