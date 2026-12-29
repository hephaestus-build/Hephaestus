package de.tum.cit.aet.hephaestus.reviews.handler;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.agentruns.runtime.SandboxLayout;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.practices.version.ReviewLimit;
import de.tum.cit.aet.hephaestus.practices.version.ReviewedBy;
import de.tum.cit.aet.hephaestus.reviews.spi.PinnedPractice;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentSnapshot;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class PracticeCatalogInjectorTest extends BaseUnitTest {
    @Test
    void shouldStageOnlyAssignedPinnedDefinitions() throws IOException {
        var mapper = new JsonMapper();
        var files = new LinkedHashMap<String, byte[]>();
        var pinned = RuntimeReviewTestData.assignment(5L, null);
        new PracticeCatalogInjector(mapper).inject(files, List.of(pinned));
        assertThat(files)
                .containsOnlyKeys(
                        SandboxLayout.PRACTICES_PREFIX + "index.json",
                        SandboxLayout.PRACTICES_PREFIX + "clear-names.md");
        assertThat(new String(files.get(SandboxLayout.PRACTICES_PREFIX + "clear-names.md"), StandardCharsets.UTF_8))
                .isEqualTo("Use clear names.");
        var index = mapper.readTree(files.get(SandboxLayout.PRACTICES_PREFIX + "index.json"));
        var fixture = mapper.readTree(Files.readString(Path.of("src/test/resources/agent/practice-index.json")));
        assertThat(index).isEqualTo(fixture);
    }

    @Test
    void shouldStageAuthoredReviewLimits() {
        var original = RuntimeReviewTestData.assignment(null, null);
        var p = original.practice();
        var d = p.definition();
        var limit = new ReviewLimit("context", "Cannot judge behavior outside the captured document.");
        var definition = new PracticeDefinition(
                d.name(),
                d.reviewOn(),
                d.appliesWhen(),
                d.about(),
                d.reads(),
                new ReviewedBy(d.reviewedBy().by(), d.reviewedBy().humanReason(), List.of(limit)),
                d.criteria(),
                d.script(),
                d.lineNotes(),
                d.guidance());
        var assignment = new ReviewAssignmentSnapshot(
                original.id(),
                original.item(),
                original.version(),
                original.people(),
                original.practiceSlug(),
                new PinnedPractice(p.practiceId(), p.practiceVersionId(), definition, p.reviewDigest(), p.method()));
        var mapper = JsonMapper.builder().build();
        var files = new LinkedHashMap<String, byte[]>();
        new PracticeCatalogInjector(mapper).inject(files, List.of(assignment));
        assertThat(mapper.readTree(files.get(SandboxLayout.PRACTICES_PREFIX + "index.json"))
                        .get(0)
                        .path("knownLimitations"))
                .isEqualTo(mapper.valueToTree(List.of(limit.description())));
    }
}
