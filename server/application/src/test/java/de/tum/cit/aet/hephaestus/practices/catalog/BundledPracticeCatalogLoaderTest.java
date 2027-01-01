package de.tum.cit.aet.hephaestus.practices.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.practices.files.ShippedPractices;
import de.tum.cit.aet.hephaestus.practices.version.BundledWorkflowCheck;
import de.tum.cit.aet.hephaestus.practices.version.CatalogPracticeDocument;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinitionValidator;
import de.tum.cit.aet.hephaestus.practices.version.PracticeFiles;
import de.tum.cit.aet.hephaestus.practices.version.ShippedWorkflows;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.cfg.JsonNodeFeature;
import tools.jackson.databind.json.JsonMapper;

class BundledPracticeCatalogLoaderTest extends BaseUnitTest {
    private static final String SLUG = "commits-are-atomic-and-cohesive";

    @Test
    void shouldOfferEachPackageWithItsPractice() {
        var mapper = JsonMapper.builder().build();
        var validator = mock(PracticeDefinitionValidator.class);
        assertThat(ShippedWorkflows.bundled()).containsKey(SLUG);
        var loader = new BundledPracticeCatalogLoader(mapper, validator);
        var workflows = ShippedWorkflows.bundled();
        for (var entry : loader.catalog().practices()) {
            var document = entry.definition();
            var tree = mapper.valueToTree(document);
            assertThat(document.definition().script()).isNull();
            if (workflows.containsKey(entry.slug())) {
                assertThat(tree.at("/workflow/key").asString()).isEqualTo(entry.slug());
                assertThat(tree.at("/workflow/practiceKey").asString()).isEqualTo(entry.slug());
                assertThat(tree.at("/workflow/files")).isEqualTo(mapper.valueToTree(workflows.get(entry.slug())));
            } else assertThat(tree.has("workflow")).isFalse();
            assertThat(mapper.treeToValue(tree, CatalogPracticeDocument.class)).isEqualTo(document);
            assertThat(mapper.treeToValue(
                            mapper.valueToTree(document.content()), CatalogPracticeDocument.Content.class))
                    .isEqualTo(document.content());
        }
    }

    @Test
    void shouldRefuseAPackageThatNamesNoPracticeOfTheCatalog() {
        var workflows = copies();
        workflows.put("not-listed", Objects.requireNonNull(workflows.get(SLUG)));
        assertInvalid(workflows, "Unexpected bundled workflows: [not-listed]");
    }

    @Test
    void shouldNameThePracticeWhenItsWorkflowHasNoMeta() {
        var workflows = copies();
        Objects.requireNonNull(workflows.get(SLUG)).put("workflow.ts", "export default async () => ({})");
        assertInvalid(workflows, SLUG + ": Export a meta object");
    }

    @Test
    void shouldNameThePracticeWhenItsProgramIsMissing() {
        var workflows = copies();
        Objects.requireNonNull(workflows.get(SLUG)).remove("workflow.ts");
        assertInvalid(workflows, SLUG + ": Add workflow.ts");
    }

    private static Map<String, Map<String, String>> copies() {
        var copies = new TreeMap<String, Map<String, String>>();
        ShippedWorkflows.bundled().forEach((slug, files) -> copies.put(slug, new TreeMap<>(files)));
        return copies;
    }

    private static void assertInvalid(Map<String, Map<String, String>> workflows, String message) {
        var check = new BundledWorkflowCheck(JsonMapper.builder().build());
        assertThatThrownBy(() -> BundledPracticeCatalogLoader.checkWorkflows(
                        ShippedCatalogFixture.LOADER.catalog(), check, workflows))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining(message);
    }

    @Test
    void shouldNameTheFileAndLineWhenStartupFails() {
        var folders = ShippedPractices.folders();
        var path = "review-ready-work/scope-one-reviewable-change";
        Objects.requireNonNull(folders.get(path)).put("practice.md", "broken");
        var files = new PracticeFiles(JsonMapper.builder().build(), mock(PracticeDefinitionValidator.class));
        var index = ShippedPractices.index();
        assertThatThrownBy(() -> BundledPracticeCatalogLoader.load(files, index, folders, Map.of()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining(path + "/practice.md:1");
    }

    @Test
    void shouldRefuseAFolderThatTheCatalogDoesNotList() {
        var folders = ShippedPractices.folders();
        folders.put("review-ready-work/not-listed", Map.of("practice.md", "x"));
        var files = new PracticeFiles(JsonMapper.builder().build(), mock(PracticeDefinitionValidator.class));
        var index = ShippedPractices.index();
        assertThatThrownBy(() -> BundledPracticeCatalogLoader.load(files, index, folders, Map.of()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("review-ready-work/not-listed");
    }

    @Test
    void shouldRefuseAListedPracticeWithoutItsFolder() {
        var folders = ShippedPractices.folders();
        var path = "review-ready-work/scope-one-reviewable-change";
        folders.remove(path);
        var files = new PracticeFiles(JsonMapper.builder().build(), mock(PracticeDefinitionValidator.class));
        var index = ShippedPractices.index();
        assertThatThrownBy(() -> BundledPracticeCatalogLoader.load(files, index, folders, Map.of()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining(path + "/practice.md");
    }

    @Test
    void shouldKeepTheDefinitionsAndOrderOfTheShippedCatalog() throws Exception {
        var json = JsonMapper.builder()
                .enable(JsonNodeFeature.WRITE_PROPERTIES_SORTED)
                .build();
        var loader = ShippedCatalogFixture.LOADER;
        var actual = new ArrayList<String>();
        for (var entry : loader.catalog().practices()) {
            var document = entry.definition();
            var group = loader.catalog().groups().stream()
                    .filter(g -> g.slug().equals(document.groupSlug()))
                    .findFirst()
                    .orElseThrow();
            var kind = document.kind().value();
            var bytes = json.writeValueAsString(json.valueToTree(document.definition()))
                    .getBytes(StandardCharsets.UTF_8);
            var digest = HexFormat.of()
                    .formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
            actual.add(entry.slug() + " " + group.position() + " " + group.slug() + " " + entry.position() + " " + kind
                    + " " + digest);
        }
        var expected =
                new ClassPathResource("practices/shipped-definitions.txt").getContentAsString(StandardCharsets.UTF_8);
        assertThat(actual).containsExactlyElementsOf(expected.lines().toList());
    }
}
