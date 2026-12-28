package de.tum.cit.aet.hephaestus.work.evidence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

class ClasspathSourceCatalogRegistryTest extends BaseUnitTest {
    private final JsonMapper mapper = JsonMapper.builder().build();

    @Test
    void shouldLoadCurrentSourcesWhenCatalogIsValid() {
        var registry = new ClasspathSourceCatalogRegistry(mapper);
        assertThat(registry.current().version()).isEqualTo(ClasspathSourceCatalogRegistry.CURRENT_VERSION);
        assertThat(registry.catalogDigest()).matches("[0-9a-f]{64}");
        assertThat(registry.current().sourcesFor("scm.file")).contains(new SourceKind("scm.repository.tree"));
        assertThat(registry.requireSource(new SourceKind("scm.repository.tree"))
                        .citation()
                        .commit())
                .isEqualTo(CitationRequirement.OPTIONAL);
        assertThat(registry.isSourceUsePermitted(
                        new SourceKind("scm.pull-request.diff"), SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW))
                .isTrue();
    }

    @Test
    void shouldRejectUnknownKindsWhenNoSourceContractApplies() {
        var registry = new ClasspathSourceCatalogRegistry(mapper);
        assertThatThrownBy(() -> registry.requireSource(new SourceKind("scm.unknown")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void shouldPreserveThePermissionsOfContract330() {
        var registry = new ClasspathSourceCatalogRegistry(mapper);
        var all = Set.of(
                SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW,
                SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY,
                SourceUsePurpose.CONVERSATIONAL_MENTORING,
                SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW);
        var expected = Map.ofEntries(
                Map.entry("docs.document.core", all),
                Map.entry("scm.pull-request.core", all),
                Map.entry("scm.pull-request.diff", all),
                Map.entry("scm.pull-request.comments", all),
                Map.entry("scm.repository.tree", all),
                Map.entry("scm.issue.core", all),
                Map.entry("scm.issue.comments", all),
                Map.entry("slack.conversation.thread", all),
                Map.entry("scm.linked-work-items", all),
                Map.entry("scm.review-threads", all),
                Map.entry("scm.general-review-comments", all),
                Map.entry("scm.pull-request.checks", all),
                Map.entry(
                        "design.work.elements",
                        Set.of(
                                SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW,
                                SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY)));
        assertThat(registry.current().sources())
                .extracting(source -> source.kind().value())
                .containsExactlyInAnyOrderElementsOf(expected.keySet());
        expected.forEach((kind, permitted) -> {
            for (var purpose : SourceUsePurpose.values()) {
                assertThat(registry.isSourceUsePermitted(new SourceKind(kind), purpose))
                        .as("%s / %s", kind, purpose)
                        .isEqualTo(permitted.contains(purpose));
            }
        });
    }

    @Test
    void shouldRejectUnknownFieldsWhenAResourceAddsUnreviewedSemantics() throws IOException {
        var catalog = read(ClasspathSourceCatalogRegistry.CATALOG_RESOURCE);
        catalog.put("futureMeaning", true);
        assertThatThrownBy(() -> registry(catalog)).hasMessageContaining("futureMeaning");
        catalog.remove("futureMeaning");
        ((ObjectNode) catalog.path("sources").get(0).path("citation")).put("futureMeaning", true);
        assertThatThrownBy(() -> registry(catalog)).hasMessageContaining("futureMeaning");
    }

    @Test
    void shouldRejectMissingAndWrongPrimitiveTypesWhenCatalogIsMalformed() throws IOException {
        var catalog = read(ClasspathSourceCatalogRegistry.CATALOG_RESOURCE);
        var source = (ObjectNode) catalog.path("sources").get(0);
        source.remove("defaultRequirement");
        assertThatThrownBy(() -> registry(catalog)).hasMessageContaining("defaultRequirement");
        source.put("defaultRequirement", "true");
        assertThatThrownBy(() -> registry(catalog)).hasMessageContaining("defaultRequirement");
    }

    @Test
    void shouldRejectAnotherVersionWhenResourcesDoNotMatchTheShippedContract() throws IOException {
        var catalog = read(ClasspathSourceCatalogRegistry.CATALOG_RESOURCE).put("version", "1.0.0");
        assertThatThrownBy(() -> registry(catalog)).hasMessageContaining("unexpected version");
    }

    @Test
    void shouldRejectDuplicateSourcesWhenIdentityIsRepeated() throws IOException {
        var catalog = read(ClasspathSourceCatalogRegistry.CATALOG_RESOURCE);
        var sources = (ArrayNode) catalog.path("sources");
        sources.add(sources.get(0).deepCopy());
        assertThatThrownBy(() -> registry(catalog)).hasMessageContaining("Duplicate source kind");
    }

    @Test
    void shouldRejectMissingEmptyUnknownOrDuplicateUsesOnStartup() throws IOException {
        var catalog = read(ClasspathSourceCatalogRegistry.CATALOG_RESOURCE);
        var source = (ObjectNode) catalog.path("sources").get(0);
        source.remove("permittedUses");
        assertThatThrownBy(() -> registry(catalog)).hasMessageContaining("permittedUses");
        var uses = source.putArray("permittedUses");
        assertThatThrownBy(() -> registry(catalog)).hasMessageContaining("permittedUses must be nonempty");
        uses.add("UNKNOWN_USE");
        assertThatThrownBy(() -> registry(catalog)).hasMessageContaining("UNKNOWN_USE");
        uses.removeAll()
                .add(SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW.name())
                .add(SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW.name());
        assertThatThrownBy(() -> registry(catalog)).hasMessageContaining("contain unique purposes");
    }

    @Test
    void shouldAcceptOnlyTheCurrentPin() {
        var registry = new ClasspathSourceCatalogRegistry(mapper);
        var reads = List.of(new SourceKind("scm.pull-request.core"));
        assertThat(registry.acceptsPin(ClasspathSourceCatalogRegistry.CURRENT_VERSION_VALUE, reads))
                .isTrue();
        assertThat(registry.acceptsPin("3.3.0", reads)).isFalse();
    }

    private ClasspathSourceCatalogRegistry registry(ObjectNode catalog) {
        return new ClasspathSourceCatalogRegistry(mapper, new ByteArrayResource(mapper.writeValueAsBytes(catalog)));
    }

    private ObjectNode read(String resource) throws IOException {
        try (InputStream input = new ClassPathResource(resource).getInputStream()) {
            return (ObjectNode) mapper.readTree(input);
        }
    }
}
