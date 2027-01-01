package de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.HeldResources;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderResource;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderResource.ResourceType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookSet;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * The webhook on the group of a connection, or one webhook for each of its projects, and its access token. A token has no
 * parent, because the group that it belongs to is not always the group of the connection.
 */
@Component
public class GitLabHeldResources implements HeldResources {

    /** Names a token without telling it. Stored rows hold this value, so its input never changes. */
    static String tokenFingerprint(BearerToken token) {
        return ProviderResource.fingerprint(
                "hephaestus/gitlab-access-token/v1" + token.token().strip());
    }

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITLAB;
    }

    @Override
    public List<ProviderResource> of(ConnectionConfig config, @Nullable CredentialBundle credential) {
        if (!(credential instanceof BearerToken token)) return List.of();
        return List.of(new ProviderResource(
                IntegrationKind.GITLAB,
                ScmOrigin.of(((GitLabConfig) config).serverUrl()).orElseThrow(),
                ResourceType.BOT_TOKEN,
                "",
                tokenFingerprint(token),
                null));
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

    /**
     * The token of a group removes the webhook of that group and of each project in it. A token ends only itself, so a
     * newer token of the connection ends no earlier one.
     */
    @Override
    public Optional<CredentialBundle> removalCredential(
            ProviderResource target, ConnectionConfig config, Supplier<Optional<CredentialBundle>> stored) {
        var gitlab = (GitLabConfig) config;
        if (ScmOrigin.of(gitlab.serverUrl()).filter(target.origin()::equals).isEmpty()) return Optional.empty();
        if (target.type() == ResourceType.BOT_TOKEN) {
            return stored.get()
                    .filter(credential -> credential instanceof BearerToken token
                            && tokenFingerprint(token).equals(target.resourceId()));
        }
        String group = gitlab.gitlabGroupId().toString();
        boolean ofGroup = target.parentId().equals(group) || target.parentId().startsWith(group + "/");
        return ofGroup ? stored.get() : Optional.empty();
    }

    /** The parent of a project webhook: the group whose credential removes it, then the project that holds it. */
    public static String projectParent(long groupId, long projectId) {
        return groupId + "/" + projectId;
    }
}
