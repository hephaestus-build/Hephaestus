package de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle;
import de.tum.cit.aet.hephaestus.connections.provider.HeldResources;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResource;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResource.ResourceType;
import de.tum.cit.aet.hephaestus.connections.provider.WebhookSet;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** The webhook on the group of a connection, or one webhook for each of its projects. */
@Component
public class GitLabHeldResources implements HeldResources {

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITLAB;
    }

    @Override
    public List<ProviderResource> of(ConnectionConfig config, @Nullable CredentialBundle credential) {
        return List.of();
    }

    @Override
    public ProviderResource hook(ConnectionConfig config, WebhookSet set, WebhookSet.Hook hook) {
        var gitlab = (GitLabConfig) config;
        Long project = hook.projectId();
        return new ProviderResource(
                IntegrationKind.GITLAB,
                ScmOrigin.of(gitlab.serverUrl()).orElseThrow(),
                project == null ? ResourceType.GROUP_HOOK : ResourceType.PROJECT_HOOK,
                project == null ? gitlab.gitlabGroupId().toString() : projectParent(gitlab.gitlabGroupId(), project),
                hook.nativeId(),
                hook.ownershipHash());
    }

    /** GitLab gives each webhook one ID, so a webhook has one exact identity. */
    @Override
    public List<ProviderResource> lessExact(ProviderResource resource) {
        return List.of();
    }

    @Override
    public boolean overlaps(ProviderResource owned, ProviderResource target) {
        return false;
    }

    /** The token of a group removes the webhook of that group and of each project in it. */
    @Override
    public Optional<CredentialBundle> removalCredential(
            ProviderResource target, ConnectionConfig config, Supplier<Optional<CredentialBundle>> stored) {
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

    /** The parent of a project webhook: the group whose credential removes it, then the project that holds it. */
    public static String projectParent(long groupId, long projectId) {
        return groupId + "/" + projectId;
    }
}
