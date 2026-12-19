package de.tum.cit.aet.hephaestus.practices;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.core.exception.InvalidInputException;
import de.tum.cit.aet.hephaestus.integration.core.framework.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.integration.scm.domain.item.PullRequestItemDescriptor;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.evidence.ClasspathSourceCatalogRegistry;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCatalogTestRegistries;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemKind;
import java.time.Clock;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/**
 * The check that a catalog definition and a folder of the practice repository pass keeps a predecessor pin only while
 * every source that the definition reads is unchanged. The save API keeps the strict check.
 */
class PredecessorPinValidationTest extends BaseUnitTest {
    private static final ItemKind KIND = new ItemKind("scm.pull_request");
    private static final PracticeDefinition ON_PREDECESSOR =
            DefinitionTestFixtures.onPredecessorContract(DefinitionTestFixtures.definition());

    private static PracticeDefinitionValidator validator(ClasspathSourceCatalogRegistry sources) {
        return new PracticeDefinitionValidator(
                sources, new PracticeItemOptions(new ItemDescriptorRegistry(List.of(new PullRequestItemDescriptor()))));
    }

    @Test
    void shouldKeepTheCatalogOrFolderPinWhileEverySourceItReadsIsUnchanged() {
        var validator = validator(
                new ClasspathSourceCatalogRegistry(JsonMapper.builder().build(), Clock.systemUTC()));

        assertThatCode(() -> validator.validateBundled(KIND, ON_PREDECESSOR)).doesNotThrowAnyException();
    }

    @Test
    void shouldRefuseTheCatalogOrFolderPinWhenASourceItReadsChanged() {
        var validator = validator(SourceCatalogTestRegistries.withChangedSource("scm.pull-request.core"));

        assertThatThrownBy(() -> validator.validateBundled(KIND, ON_PREDECESSOR))
                .isInstanceOf(InvalidInputException.class);
    }

    @Test
    void shouldRefuseAHandAuthoredPredecessorPinThroughTheSaveApi() {
        var validator = validator(
                new ClasspathSourceCatalogRegistry(JsonMapper.builder().build(), Clock.systemUTC()));

        assertThatThrownBy(() -> validator.validate(KIND, ON_PREDECESSOR)).isInstanceOf(InvalidInputException.class);
    }
}
