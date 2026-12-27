package de.tum.cit.aet.hephaestus.practices.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.practices.files.ShippedPractices;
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
    @Test
    void shouldNameTheFileAndLineWhenStartupFails() {
        var folders = ShippedPractices.folders();
        var path = "review-ready-work/scope-one-reviewable-change";
        Objects.requireNonNull(folders.get(path)).put("practice.md", "broken");
        var files = new PracticeFiles(JsonMapper.builder().build(), mock(PracticeDefinitionValidator.class));
        var index = ShippedPractices.index();
        assertThatThrownBy(() -> BundledPracticeCatalogLoader.load(files, index, folders))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining(path + "/practice.md:1");
    }

    @Test
    void shouldRefuseAFolderThatTheCatalogDoesNotList() {
        var folders = ShippedPractices.folders();
        folders.put("review-ready-work/not-listed", Map.of("practice.md", "x"));
        var files = new PracticeFiles(JsonMapper.builder().build(), mock(PracticeDefinitionValidator.class));
        var index = ShippedPractices.index();
        assertThatThrownBy(() -> BundledPracticeCatalogLoader.load(files, index, folders))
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
        assertThatThrownBy(() -> BundledPracticeCatalogLoader.load(files, index, folders))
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
