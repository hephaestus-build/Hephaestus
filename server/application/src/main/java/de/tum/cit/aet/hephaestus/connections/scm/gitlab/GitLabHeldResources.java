package de.tum.cit.aet.hephaestus.connections.scm.gitlab;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.CredentialBundle;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig.GitLabConfig;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter.Resource;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter.ResourceType;
import de.tum.cit.aet.hephaestus.connections.repair.HeldResources;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** The hook on the group of a connection, or one hook for each of its projects. */
@Component
public class GitLabHeldResources implements HeldResources {

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITLAB;
    }

    @Override
    public List<Resource> of(
            @Nullable String instanceKey, ConnectionConfig config, @Nullable CredentialBundle credential) {
        var gitlab = (GitLabConfig) config;
        String origin = ScmOrigin.of(gitlab.serverUrl()).orElseThrow();
        if (gitlab.gitlabWebhookId() == null) {
            return gitlab.projectHooks().stream()
                    .map(hook -> new Resource(
                            IntegrationKind.GITLAB,
                            origin,
                            ResourceType.PROJECT_HOOK,
                            projectParent(gitlab.gitlabGroupId(), hook.projectId()),
                            Long.toString(hook.hookId()),
                            gitlab.webhookOwnershipHash()))
                    .toList();
        }
        return List.of(new Resource(
                IntegrationKind.GITLAB,
                origin,
                ResourceType.GROUP_HOOK,
                gitlab.gitlabGroupId().toString(),
                gitlab.gitlabWebhookId().toString(),
                gitlab.webhookOwnershipHash()));
    }

    /** GitLab gives each hook one ID, so a hook has one exact identity. */
    @Override
    public List<Resource> lessExact(Resource resource) {
        return List.of();
    }

    @Override
    public boolean overlaps(Resource owned, Resource target) {
        return false;
    }

    /** The token of a group removes the hook of that group and of each project in it. */
    @Override
    public Optional<CredentialBundle> removalCredential(
            Resource target, ConnectionConfig config, Supplier<Optional<CredentialBundle>> stored) {
        var gitlab = (GitLabConfig) config;
        String group = gitlab.gitlabGroupId().toString();
        boolean ofGroup = target.parentId().equals(group) || target.parentId().startsWith(group + "/");
        return ofGroup
                        && ScmOrigin.of(gitlab.serverUrl())
                                .filter(target.origin()::equals)
                                .isPresent()
                ? stored.get()
                : Optional.empty();
    }

    /** The parent of a project hook: the group whose credential removes it, then the project that holds it. */
    static String projectParent(long groupId, long projectId) {
        return groupId + "/" + projectId;
    }
}
