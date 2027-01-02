package de.tum.cit.aet.hephaestus.learning.version;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceKind;
import de.tum.cit.aet.hephaestus.context.entities.items.chat.item.ThreadItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.docs.item.DocumentItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.PullRequestItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.evidence.WorkDeclarations;
import de.tum.cit.aet.hephaestus.context.evidence.submission.adapter.CapturedBoardDescriptor;
import de.tum.cit.aet.hephaestus.context.integrations.figma.entities.items.FigmaFileDescriptor;
import de.tum.cit.aet.hephaestus.learning.version.dto.PracticeItemTypeOptionDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.AboutRole;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.ToolManifests;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class PracticeDefinitionOptionsServiceTest extends BaseUnitTest {
    @Test
    void offersSubmittedDesignReadsAndAddsFileEventsOnlyWhenConnected() {
        var items = new ItemDescriptorRegistry(
                List.of(new CapturedBoardDescriptor(), new FigmaFileDescriptor()), ToolManifests.all());
        var work = mock(WorkDeclarations.class);
        var options = new PracticeDefinitionOptionsService(items, ToolManifests.all(), work);
        var submitted = options.options(10L).itemTypes().getFirst();
        assertThat(submitted.readSources())
                .extracting(source -> source.source())
                .containsExactlyInAnyOrder("design.content", "design.work.elements");
        assertThat(submitted.events()).isEmpty();
        assertThat(submitted.aboutRoles()).isEmpty();
        assertThat(submitted.feedbackOnWork()).isFalse();
        var file = mock(WorkDeclarations.Declaration.class);
        when(file.kind()).thenReturn(FigmaFileDescriptor.FILE);
        when(file.sources()).thenReturn(Set.of(new SourceKind("design.content"), new SourceKind("design.file.node")));
        when(work.connected(10L)).thenReturn(List.of(file));
        when(work.commentsOn(FigmaFileDescriptor.FILE)).thenReturn(true);
        var connected = options.options(10L).itemTypes().getFirst();
        assertThat(connected.readSources())
                .extracting(source -> source.source())
                .containsExactlyInAnyOrder("design.content", "design.file.node", "design.work.elements");
        assertThat(connected.events()).extracting(event -> event.name()).containsExactly("new_version");
        assertThat(connected.aboutRoles()).containsExactly(AboutRole.AUTHOR);
        assertThat(connected.feedbackOnWork()).isTrue();
    }

    @Test
    void shouldNameTheToolOfAnEventAndWhetherItIsConnected() {
        var items = new ItemDescriptorRegistry(List.of(new PullRequestItemDescriptor()), ToolManifests.all());
        var sources = mock(WorkDeclarations.class);
        var selected = mock(WorkDeclarations.Declaration.class);
        when(selected.kind()).thenReturn(new ItemKind("github.pull_request"));
        when(sources.connected(10L)).thenReturn(List.of(selected));
        var result = new PracticeDefinitionOptionsService(items, ToolManifests.all(), sources).options(10L);
        assertThat(result.itemTypes())
                .singleElement()
                .satisfies(type -> assertThat(type.events()).isNotEmpty().allSatisfy(option -> {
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
        var items = new ItemDescriptorRegistry(List.of(new PullRequestItemDescriptor()), ToolManifests.all());
        var result = new PracticeDefinitionOptionsService(items, ToolManifests.all(), sources).options(10L);
        assertThat(result.itemTypes()).singleElement().satisfies(type -> {
            assertThat(type.readSources()).isEmpty();
        });
    }

    @Test
    void offersCommentsAboutTheAuthorWhenTheIntegrationDeclaresThem() {
        List<ItemDescriptor> types =
                List.of(new PullRequestItemDescriptor(), new ThreadItemDescriptor(), new DocumentItemDescriptor());
        var items = new ItemDescriptorRegistry(types, ToolManifests.all());
        var registry = mock(WorkDeclarations.class);
        when(registry.commentsOn(new ItemKind(ItemKind.GITHUB_PULL_REQUEST))).thenReturn(true);
        when(registry.commentsOn(new ItemKind(ItemKind.DOCUMENT))).thenReturn(true);
        when(registry.commentsOn(new ThreadItemDescriptor().kind())).thenReturn(false);
        var connected = types.stream().map(item -> declaration(item.kind())).toList();
        when(registry.connected(10L)).thenReturn(connected);
        var result = new PracticeDefinitionOptionsService(items, ToolManifests.all(), registry).options(10L);
        assertThat(result.itemTypes())
                .extracting(PracticeItemTypeOptionDTO::kind, PracticeItemTypeOptionDTO::feedbackOnWork)
                .containsExactlyInAnyOrder(
                        tuple("pull_request", true), tuple("thread", false), tuple("document", true));
    }

    private static WorkDeclarations.Declaration declaration(ItemKind kind) {
        var declaration = mock(WorkDeclarations.Declaration.class);
        when(declaration.kind()).thenReturn(kind);
        return declaration;
    }
}
