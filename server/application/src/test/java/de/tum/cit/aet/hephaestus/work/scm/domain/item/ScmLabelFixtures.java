package de.tum.cit.aet.hephaestus.work.scm.domain.item;

import de.tum.cit.aet.hephaestus.work.provider.github.GitHubManifest;
import de.tum.cit.aet.hephaestus.work.provider.gitlab.GitLabManifest;
import de.tum.cit.aet.hephaestus.work.registry.IntegrationManifestRegistry;
import de.tum.cit.aet.hephaestus.work.registry.ItemDescriptorRegistry;
import java.util.List;

public final class ScmLabelFixtures {
    private ScmLabelFixtures() {}

    public static IntegrationManifestRegistry manifests() {
        return new IntegrationManifestRegistry(List.of(new GitHubManifest(), new GitLabManifest()));
    }

    static ScmLabels labels() {
        return new ScmLabels(manifests(), descriptors());
    }

    static ItemDescriptorRegistry descriptors() {
        return new ItemDescriptorRegistry(List.of(
                new RepositoryItemDescriptor(),
                new FileItemDescriptor(),
                new IssueItemDescriptor(),
                new PullRequestItemDescriptor(),
                new PullRequestReviewItemDescriptor()));
    }
}
