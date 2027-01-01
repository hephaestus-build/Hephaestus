package de.tum.cit.aet.hephaestus.work.scm.domain.item;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabWorkItemDescriptor;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabMergeRequestDescriptor;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabProjectDescriptor;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.integrations.github.GitHubManifest;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabManifest;
import de.tum.cit.aet.hephaestus.work.registry.IntegrationManifestRegistry;
import de.tum.cit.aet.hephaestus.work.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredWorkReader;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

public final class ScmLabelFixtures {
    private ScmLabelFixtures() {}

    public static IntegrationManifestRegistry manifests() {
        return new IntegrationManifestRegistry(List.of(new GitHubManifest(), new GitLabManifest()));
    }

    static ScmItemAccess items(ItemRef... refs) {
        var index = mock(ItemIndexService.class);
        var selections = mock(ScmItemQueryRepository.class);
        for (var ref : refs) {
            if (ref.kind().isRepository())
                when(selections.repositoryRow(
                                ref.workspaceId(), Objects.requireNonNull(ref.connectionId()), ref.itemId()))
                        .thenReturn(Optional.of(ref.itemId()));
            else {
                when(selections.workRow(
                                ref.workspaceId(),
                                Objects.requireNonNull(ref.connectionId()),
                                ref.itemId(),
                                ref.kind().value()))
                        .thenReturn(Optional.of(ref.itemId()));
                when(index.parentId(ref)).thenReturn(Optional.of(refs[0].itemId()));
            }
            when(index.find(ref.workspaceId(), ref.itemId()))
                    .thenReturn(Optional.of(new ItemIndexService.IndexedItem(ref, false)));
        }
        return new ScmItemAccess(
                index, mock(ScmItemRows.class), selections, mock(StoredWorkReader.class), manifests(), descriptors());
    }

    static ItemDescriptorRegistry descriptors() {
        return new ItemDescriptorRegistry(List.of(
                new GitLabProjectDescriptor(),
                new GitLabMergeRequestDescriptor(),
                new GitLabWorkItemDescriptor(),
                new RepositoryItemDescriptor(),
                new IssueItemDescriptor(),
                new PullRequestItemDescriptor(),
                new PullRequestReviewItemDescriptor()));
    }
}
