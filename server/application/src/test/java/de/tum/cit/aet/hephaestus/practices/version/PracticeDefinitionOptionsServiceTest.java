package de.tum.cit.aet.hephaestus.practices.version;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.practices.version.dto.PracticeItemTypeOptionDTO;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.chat.item.ThreadItemDescriptor;
import de.tum.cit.aet.hephaestus.work.docs.item.DocumentItemDescriptor;
import de.tum.cit.aet.hephaestus.work.evidence.ClasspathSourceCatalogRegistry;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCatalog;
import de.tum.cit.aet.hephaestus.work.evidence.SourceContract;
import de.tum.cit.aet.hephaestus.work.evidence.SourceContractVersion;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.PullRequestItemDescriptor;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.PullRequestReviewItemDescriptor;
import de.tum.cit.aet.hephaestus.work.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.work.spi.ItemEventCoverage;
import de.tum.cit.aet.hephaestus.work.spi.ItemEventDefinition;
import de.tum.cit.aet.hephaestus.work.spi.ItemEventName;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ReviewCapabilities;
import de.tum.cit.aet.hephaestus.workspaces.spi.AboutRole;
import java.time.Clock;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class PracticeDefinitionOptionsServiceTest extends BaseUnitTest {
    @Test
    void shouldUseTheRegisteredProviderAndConnectedCoverageForEventOptions() {
        var items = mock(ItemDescriptorRegistry.class);
        var sources = mock(ClasspathSourceCatalogRegistry.class);
        var catalog = mock(SourceCatalog.class);
        var coverage = mock(ItemEventCoverage.class);
        var descriptor = mock(ItemDescriptor.class);
        var event = mock(ItemEventDefinition.class);
        var name = new ItemEventName("scm.pull_request.opened");
        when(items.all()).thenReturn(List.of(descriptor));
        when(sources.current()).thenReturn(catalog);
        when(catalog.version()).thenReturn(new SourceContractVersion("3.2.0"));
        when(catalog.sources()).thenReturn(List.of());
        when(descriptor.kind()).thenReturn(new ItemKind("scm.pull_request"));
        when(descriptor.words())
                .thenReturn(new ItemDescriptor.WorkWords(
                        "Pull request",
                        new ItemDescriptor.Words("pull request", "pull requests"),
                        new ItemDescriptor.Words("line", "lines")));
        when(descriptor.roles()).thenReturn(Set.of(AboutRole.AUTHOR));
        when(descriptor.events()).thenReturn(List.of(event));
        when(descriptor.reviewCapabilities())
                .thenReturn(
                        new ReviewCapabilities(List.of(), List.of(), Set.of(), Set.of(), Set.of(), Set.of(), false));
        when(event.name()).thenReturn(name);
        when(event.displayName()).thenReturn("Opened");
        when(event.bindableForAuthoring()).thenReturn(true);
        when(coverage.connectedCoverage(10L)).thenReturn(Set.of(name));
        when(coverage.raisedBy(name)).thenReturn(Set.of(IntegrationKind.GITHUB));
        var result = new PracticeDefinitionOptionsService(items, sources, coverage).options(10L);
        assertThat(result.itemTypes())
                .singleElement()
                .satisfies(type -> assertThat(type.events()).singleElement().satisfies(option -> {
                    assertThat(option.connected()).isTrue();
                    assertThat(option.raisedBy()).containsExactly(IntegrationKind.GITHUB);
                }));
    }

    @Test
    void shouldKeepScanOnlySourcesOutOfTheParentItemReadOptions() {
        var registry = new ClasspathSourceCatalogRegistry(JsonMapper.builder().build(), Clock.systemUTC());
        var tree = registry.requireSource(new SourceKind("scm.repository.tree"));
        var fileOnly = new SourceContract(
                new SourceKind("custom.file.content"),
                tree.displayName(),
                tree.description(),
                tree.selectionScope(),
                Set.of("scm.file"),
                tree.defaultRequirement(),
                tree.authority(),
                tree.identityPolicy(),
                tree.completenessPolicy(),
                tree.requiredQuality(),
                tree.privacyClass(),
                tree.supportedAbsenceStates(),
                tree.retentionPolicy(),
                tree.erasurePolicy(),
                tree.useDecisionIds(),
                tree.citation());
        var sources = mock(ClasspathSourceCatalogRegistry.class);
        when(sources.current()).thenReturn(new SourceCatalog(registry.current().version(), List.of(fileOnly)));
        var items = mock(ItemDescriptorRegistry.class);
        when(items.all()).thenReturn(List.of(new PullRequestItemDescriptor()));
        var result = new PracticeDefinitionOptionsService(items, sources, mock(ItemEventCoverage.class)).options(null);
        assertThat(result.itemTypes()).singleElement().satisfies(type -> {
            assertThat(type.scanItemKinds()).contains("scm.file");
            assertThat(type.readSources()).isEmpty();
        });
    }

    @Test
    void shouldSayThatOnlyWorkOnTheCodeHostAboutItsAuthorCarriesFeedbackOnTheWork() {
        var items = mock(ItemDescriptorRegistry.class);
        when(items.all())
                .thenReturn(List.of(
                        new PullRequestItemDescriptor(),
                        new PullRequestReviewItemDescriptor(),
                        new ThreadItemDescriptor(),
                        new DocumentItemDescriptor()));
        var registry = new ClasspathSourceCatalogRegistry(JsonMapper.builder().build(), Clock.systemUTC());
        var result = new PracticeDefinitionOptionsService(items, registry, mock(ItemEventCoverage.class)).options(null);
        assertThat(result.itemTypes())
                .extracting(PracticeItemTypeOptionDTO::kind, PracticeItemTypeOptionDTO::feedbackOnWork)
                .containsExactly(
                        tuple("scm.pull_request", true),
                        // A review is about its reviewer, and feedback about reviewing stays private.
                        tuple("scm.pull_request_review", false),
                        tuple("chat.thread", false),
                        tuple("docs.document", false));
    }
}
