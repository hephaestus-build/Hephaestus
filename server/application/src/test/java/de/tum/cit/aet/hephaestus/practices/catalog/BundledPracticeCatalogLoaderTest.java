package de.tum.cit.aet.hephaestus.practices.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.practices.files.ShippedPractices;
import de.tum.cit.aet.hephaestus.practices.version.BundledWorkflowCheck;
import de.tum.cit.aet.hephaestus.practices.version.CatalogPracticeDocument;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinitionValidator;
import de.tum.cit.aet.hephaestus.practices.version.PracticeFiles;
import de.tum.cit.aet.hephaestus.practices.version.PracticeIdentities;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.Map;
import java.util.Objects;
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
        assertThat(ShippedPractices.workflows()).hasSize(34);
        var loader = new BundledPracticeCatalogLoader(mapper, validator);
        var workflows = ShippedPractices.workflows();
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
        var workflows = ShippedPractices.workflows();
        workflows.put("not-listed", Objects.requireNonNull(workflows.get(SLUG)));
        assertInvalid(workflows, "Unexpected bundled workflows: [not-listed]");
    }

    @Test
    void shouldNameThePracticeWhenItsPackageHasAnotherName() {
        var workflows = ShippedPractices.workflows();
        var files = Objects.requireNonNull(workflows.get(SLUG));
        files.replace(
                "workflow.json",
                Objects.requireNonNull(files.get("workflow.json")).replaceFirst("\"name\": \"", "\"name\": \"Not "));
        assertInvalid(workflows, SLUG + ": The practice and package names differ.");
    }

    @Test
    void shouldNameThePracticeWhenItsProgramIsMissing() {
        var workflows = ShippedPractices.workflows();
        Objects.requireNonNull(workflows.get(SLUG)).remove("workflow.ts");
        assertInvalid(workflows, SLUG + ": A package needs");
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
    void shouldKeepTheDefinitionsOrderAndIdentitiesOfTheShippedCatalog() throws Exception {
        var json = JsonMapper.builder()
                .enable(JsonNodeFeature.WRITE_PROPERTIES_SORTED)
                .build();
        var loader = ShippedCatalogFixture.LOADER;
        var identities = new PracticeIdentities(loader);
        var actual = new ArrayList<String>();
        for (var entry : loader.catalog().practices()) {
            var document = entry.definition();
            var group = loader.catalog().groups().stream()
                    .filter(g -> g.slug().equals(document.groupSlug()))
                    .findFirst()
                    .orElseThrow();
            var kind = document.kind().value();
            var identity = identities.keyOf(entry.slug(), kind).orElseThrow();
            var bytes = json.writeValueAsString(json.valueToTree(document.definition()))
                    .getBytes(StandardCharsets.UTF_8);
            var digest = HexFormat.of()
                    .formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
            actual.add(entry.slug() + " " + group.position() + " " + group.slug() + " " + entry.position() + " " + kind
                    + " " + identity + " " + digest);
        }
        var expected =
                new ClassPathResource("practices/shipped-definitions.txt").getContentAsString(StandardCharsets.UTF_8);
        assertThat(actual).containsExactlyElementsOf(expected.lines().toList());
    }
}
