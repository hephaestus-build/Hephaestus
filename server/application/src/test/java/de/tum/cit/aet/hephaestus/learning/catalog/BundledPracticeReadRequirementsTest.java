package de.tum.cit.aet.hephaestus.learning.catalog;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.context.entities.items.SourceKind;
import de.tum.cit.aet.hephaestus.context.entities.items.chat.item.ThreadItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.docs.item.DocumentItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.IssueItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.PullRequestItemDescriptor;
import de.tum.cit.aet.hephaestus.context.evidence.WorkDeclarations;
import de.tum.cit.aet.hephaestus.learning.contract.ReadNeed;
import de.tum.cit.aet.hephaestus.learning.version.PracticeDefinitionValidator;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.ToolManifests;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import tools.jackson.databind.json.JsonMapper;

class BundledPracticeReadRequirementsTest extends BaseUnitTest {

    private final JsonMapper objectMapper = JsonMapper.builder().build();
    private final ItemDescriptorRegistry itemOptions = new ItemDescriptorRegistry(
            List.of(
                    new PullRequestItemDescriptor(),
                    new IssueItemDescriptor(),
                    new ThreadItemDescriptor(),
                    new DocumentItemDescriptor()),
            ToolManifests.all());
    private final BundledPracticeCatalogLoader loader = new BundledPracticeCatalogLoader(
            objectMapper,
            new PracticeDefinitionValidator(Mockito.mock(WorkDeclarations.class), itemOptions, ToolManifests.all()));

    @Test
    void shouldProvideApplicableSourcesForEveryAuthorableItemKind() {
        for (var descriptor : itemOptions.all()) {
            var kind = descriptor.kind();
            assertThat(itemOptions.sourcesFor(kind.value()))
                    .as(
                            "item kind '%s' can be authored against but no source declares it applies; a practice "
                                    + "written on it would refuse every review that selected it",
                            kind)
                    .isNotEmpty();
        }
    }

    @Test
    void shouldRequireCompleteCaptureOnlyFromSourcesThatCanProvideIt() {
        loader.catalog()
                .practices()
                .forEach(practice -> practice.definition().definition().reads().sources().stream()
                        .filter(need -> need.need() == ReadNeed.COMPLETE)
                        .forEach(need -> assertThat(itemOptions
                                        .sourcesFor(practice.definition().kind().value())
                                        .contains(need.source()))
                                .as("%s requires complete capture of %s", practice.slug(), need.source())
                                .isTrue()));
    }

    @Test
    void shouldKeepChangedCodeAbsenceClaimsWithinTheDiff() {
        assertThat(loader.catalog().practices())
                .filteredOn(practice -> Set.of(
                                "handles-errors-instead-of-swallowing-them",
                                "validates-and-escapes-untrusted-input",
                                "keeps-views-free-of-networking-and-persistence")
                        .contains(practice.slug()))
                .hasSize(3)
                .allSatisfy(practice -> assertThat(practice.definition().definition().reads().sources().stream()
                                .filter(need -> need.need() == ReadNeed.COMPLETE)
                                .map(need -> need.source()))
                        .containsExactly(new SourceKind("scm.pull-request.diff")));
    }

    @Test
    void shouldLimitChangedFilesToTheLanguagesOfThePractice() {
        var filters = loader.catalog().practices().stream()
                .map(entry -> entry.definition().definition().reads().extensions())
                .filter(Objects::nonNull)
                .map(Objects::requireNonNull)
                .toList();
        assertThat(filters).hasSize(10);
        assertThat(filters).filteredOn(List.of(".swift")::equals).hasSize(5);
        assertThat(filters)
                .filteredOn(list -> list.size() > 1)
                .hasSize(5)
                .allSatisfy(list -> assertThat(list).hasSize(26).contains(".swift", ".java", ".ts"));
    }
}
