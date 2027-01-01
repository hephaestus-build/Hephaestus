package de.tum.cit.aet.hephaestus.work.integrations.github;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.connections.connection.ItemReaders;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.contract.WorkItems;
import de.tum.cit.aet.hephaestus.work.evidence.WorkDeclarations;
import de.tum.cit.aet.hephaestus.work.registry.IntegrationManifestRegistry;
import de.tum.cit.aet.hephaestus.work.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.IssueItemDescriptor;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.PullRequestItemDescriptor;
import de.tum.cit.aet.hephaestus.work.spi.CopyCapability;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class WorkDeclarationTest extends BaseUnitTest {
    @Test
    void authoringAndDeliveryRequireTheSameConnectedKindPartAndDestination() {
        var subjects = mock(GitHubSubjects.class);
        var read = new GitHubRead(mock(), mock(), mock(), subjects, mock(), mock(), mock());
        var integration =
                new GitHubIntegration().gitHubWork(read, mock(), new GitHubObservations(), new GitHubActions(subjects));
        var connections = mock(ItemReaders.class);
        var items = mock(WorkItems.class);
        var declarations = new WorkDeclarations(
                List.of(integration),
                new IntegrationManifestRegistry(List.of(new GitHubManifest())),
                new ItemDescriptorRegistry(List.of(new PullRequestItemDescriptor(), new IssueItemDescriptor())),
                connections,
                items);
        var pull = new ItemKind(ItemKind.GITHUB_PULL_REQUEST);
        var ids = Set.of(11L, 12L, 13L, 14L);
        when(items.items(1, ids))
                .thenReturn(List.of(
                        new WorkItems.Stored(11, pull.value(), null, 2L, null, null),
                        new WorkItems.Stored(12, ItemKind.GITHUB_ISSUE, null, 2L, null, null),
                        new WorkItems.Stored(13, ItemKind.GITLAB_MERGE_REQUEST, null, 2L, null, null),
                        new WorkItems.Stored(14, pull.value(), null, 3L, null, null)));
        when(connections.active(1)).thenReturn(Map.of(2L, "github", 3L, "gitlab"));
        var offered = declarations.connected(1);
        assertThat(offered)
                .extracting(WorkDeclarations.Declaration::kind)
                .containsExactlyInAnyOrder(pull, new ItemKind(ItemKind.GITHUB_ISSUE));
        var delivery = declarations.selected(1, ids);
        assertThat(delivery).containsOnlyKeys(11L, 12L);
        for (var declaration : offered) {
            var change = declaration.kind().equals(pull);
            assertThat(declaration).isEqualTo(delivery.get(change ? 11L : 12L));
            assertThat(declaration.permits(Set.of("change"), CopyCapability.SUMMARY))
                    .isEqualTo(change);
            assertThat(declaration.permits(Set.of("change", "unknown"), CopyCapability.SUMMARY))
                    .isFalse();
            assertThat(declaration.permits(Set.of("change"), CopyCapability.CONVERSATION))
                    .isFalse();
            assertThat(declaration.permits(Set.of(), CopyCapability.SUMMARY)).isFalse();
        }
        when(connections.active(1)).thenReturn(Map.of(7L, "github"));
        assertThat(declarations.selected(1, ids)).isEmpty();
        when(connections.active(1)).thenReturn(Map.of());
        assertThat(declarations.connected(1)).isEmpty();
        assertThat(declarations.selected(1, ids)).isEmpty();
        assertThat(declarations.connected(2)).isEmpty();
    }
}
