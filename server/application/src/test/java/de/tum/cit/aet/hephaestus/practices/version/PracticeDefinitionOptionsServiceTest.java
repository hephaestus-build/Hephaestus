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
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.evidence.WorkDeclarations;
import de.tum.cit.aet.hephaestus.work.integrations.figma.FigmaFileDescriptor;
import de.tum.cit.aet.hephaestus.work.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.PullRequestItemDescriptor;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.PullRequestReviewItemDescriptor;
import de.tum.cit.aet.hephaestus.work.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.work.spi.ItemEventCoverage;
import de.tum.cit.aet.hephaestus.work.spi.ItemEventDefinition;
import de.tum.cit.aet.hephaestus.work.spi.ItemEventName;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ReviewCapabilities;
import de.tum.cit.aet.hephaestus.work.submission.adapter.CapturedBoardDescriptor;
import de.tum.cit.aet.hephaestus.workspaces.spi.AboutRole;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class PracticeDefinitionOptionsServiceTest extends BaseUnitTest {
    @Test
    void offersSubmittedDesignReadsAndAddsFileEventsOnlyWhenConnected() {
        var items = new ItemDescriptorRegistry(List.of(new CapturedBoardDescriptor(), new FigmaFileDescriptor()));
        var work = mock(WorkDeclarations.class);
        var options = new PracticeDefinitionOptionsService(items, work, mock(ItemEventCoverage.class));
        var submitted = options.options(10L).itemTypes().getFirst();
        assertThat(submitted.readSources())
                .extracting(source -> source.source())
                .containsExactlyInAnyOrder("design.content", "design.work.elements");
        assertThat(submitted.events()).isEmpty();
        assertThat(submitted.aboutRoles()).isEmpty();
        assertThat(submitted.feedbackOnWork()).isFalse();
        var file = mock(WorkDeclarations.Declaration.class);
        when(file.kind()).thenReturn(FigmaFileDescriptor.FILE);
        when(file.sources()).thenReturn(Set.of(new SourceKind("design.content"), new SourceKind("design.file.pages")));
        when(work.connected(10L)).thenReturn(List.of(file));
        when(work.commentsOn(FigmaFileDescriptor.FILE)).thenReturn(true);
        var connected = options.options(10L).itemTypes().getFirst();
        assertThat(connected.readSources())
                .extracting(source -> source.source())
                .containsExactlyInAnyOrder("design.content", "design.file.pages", "design.work.elements");
        assertThat(connected.events()).extracting(event -> event.name()).containsExactly("new_version");
        assertThat(connected.aboutRoles()).containsExactly(AboutRole.AUTHOR);
        assertThat(connected.feedbackOnWork()).isTrue();
    }

    @Test
    void shouldUseTheRegisteredProviderAndConnectedCoverageForEventOptions() {
        var items = mock(ItemDescriptorRegistry.class);
        var sources = mock(WorkDeclarations.class);
        var coverage = mock(ItemEventCoverage.class);
        var descriptor = mock(ItemDescriptor.class);
        var event = mock(ItemEventDefinition.class);
        var name = new ItemEventName("github.pull_request.opened");
        when(items.all()).thenReturn(List.of(descriptor));
        var selected = mock(WorkDeclarations.Declaration.class);
        when(selected.kind()).thenReturn(new ItemKind("github.pull_request"));
        when(sources.connected(10L)).thenReturn(List.of(selected));
        when(descriptor.kind()).thenReturn(new ItemKind("github.pull_request"));
        when(descriptor.reviewable()).thenReturn(true);
        when(descriptor.roles()).thenReturn(Set.of(AboutRole.AUTHOR));
        when(descriptor.events()).thenReturn(List.of(event));
        when(descriptor.reviewCapabilities())
                .thenReturn(new ReviewCapabilities(List.of(), List.of(), Set.of(), Set.of()));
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
    void shouldOmitSourcesForOtherItemKinds() {
        var sources = mock(WorkDeclarations.class);
        var selected = mock(WorkDeclarations.Declaration.class);
        when(selected.kind()).thenReturn(new ItemKind("github.pull_request"));
        when(selected.sources()).thenReturn(Set.of(new SourceKind("scm.issue.core")));
        when(sources.connected(10L)).thenReturn(List.of(selected));
        var items = mock(ItemDescriptorRegistry.class);
        when(items.all()).thenReturn(List.of(new PullRequestItemDescriptor()));
        var result = new PracticeDefinitionOptionsService(items, sources, mock(ItemEventCoverage.class)).options(10L);
        assertThat(result.itemTypes()).singleElement().satisfies(type -> {
            assertThat(type.readSources()).isEmpty();
        });
    }

    @Test
    void offersCommentsAboutTheAuthorWhenTheIntegrationDeclaresThem() {
        var items = mock(ItemDescriptorRegistry.class);
        when(items.all())
                .thenReturn(List.of(
                        new PullRequestItemDescriptor(),
                        new PullRequestReviewItemDescriptor(),
                        new ThreadItemDescriptor(),
                        new DocumentItemDescriptor()));
        var registry = mock(WorkDeclarations.class);
        when(registry.commentsOn(new ItemKind(ItemKind.GITHUB_PULL_REQUEST))).thenReturn(true);
        when(registry.commentsOn(new ItemKind(ItemKind.DOCUMENT))).thenReturn(true);
        when(registry.commentsOn(new ThreadItemDescriptor().kind())).thenReturn(false);
        var result = new PracticeDefinitionOptionsService(items, registry, mock(ItemEventCoverage.class)).options(null);
        assertThat(result.itemTypes())
                .extracting(PracticeItemTypeOptionDTO::kind, PracticeItemTypeOptionDTO::feedbackOnWork)
                .containsExactlyInAnyOrder(
                        tuple("change", true),
                        // A review is about its reviewer, and feedback about reviewing stays private.
                        tuple("review", false),
                        tuple("conversation", false),
                        tuple("document", true));
    }
}
