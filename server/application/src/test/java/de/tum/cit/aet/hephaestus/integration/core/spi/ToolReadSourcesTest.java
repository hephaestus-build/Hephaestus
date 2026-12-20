package de.tum.cit.aet.hephaestus.integration.core.spi;

import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaModifier;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.evidence.ClasspathSourceCatalogRegistry;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemDescriptor;
import java.time.Clock;
import java.util.Set;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/**
 * The validator refuses questions on a source that a session reads only with tools, so it protects authors only while
 * every item kind that offers the checkout marks it. A new item kind is found here without being listed.
 */
class ToolReadSourcesTest extends BaseUnitTest {

    private static final SourceKind CHECKOUT = new SourceKind("scm.repository.tree");

    @Test
    void shouldMarkTheCheckoutOnEveryItemKindWhoseCatalogOffersIt() throws Exception {
        var catalog = new ClasspathSourceCatalogRegistry(JsonMapper.builder().build(), Clock.systemUTC()).current();
        var descriptors = new ClassFileImporter()
                        .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                        .importPackages("de.tum.cit.aet.hephaestus")
                        .stream()
                        .filter(type -> type.isAssignableTo(ItemDescriptor.class)
                                && !type.isInterface()
                                && !type.getModifiers().contains(JavaModifier.ABSTRACT))
                        .toList();
        assertThat(descriptors).isNotEmpty();

        for (var type : descriptors) {
            var descriptor =
                    (ItemDescriptor) type.reflect().getDeclaredConstructor().newInstance();
            String kind = descriptor.kind().value();
            assertThat(descriptor.reviewCapabilities().toolReadSources())
                    .as("the sources that only tools read on %s", kind)
                    .isEqualTo(catalog.sourcesFor(kind).contains(CHECKOUT) ? Set.of(CHECKOUT) : Set.of());
        }
    }
}
