package de.tum.cit.aet.hephaestus.work.scm.domain.item;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.integrations.github.GitHubManifest;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabManifest;
import de.tum.cit.aet.hephaestus.work.registry.IntegrationManifestRegistry;
import de.tum.cit.aet.hephaestus.work.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredWorkReader;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import java.util.List;
import java.util.Optional;

public final class ScmLabelFixtures {
    private ScmLabelFixtures() {}

    public static IntegrationManifestRegistry manifests() {
        return new IntegrationManifestRegistry(List.of(new GitHubManifest(), new GitLabManifest()));
    }

    static ScmItemAccess items(ItemRef... refs) {
        var index = mock(ItemIndexService.class);
        for (var ref : refs) {
            when(index.find(ref.workspaceId(), ref.itemId()))
                    .thenReturn(Optional.of(new ItemIndexService.IndexedItem(ref, false, 1L)));
        }
        return new ScmItemAccess(
                index, mock(ScmItemQueryRepository.class), mock(StoredWorkReader.class), manifests(), descriptors());
    }

    static ItemDescriptorRegistry descriptors() {
        return new ItemDescriptorRegistry(List.of(
                new RepositoryItemDescriptor(),
                new IssueItemDescriptor(),
                new PullRequestItemDescriptor(),
                new PullRequestReviewItemDescriptor()));
    }
}
