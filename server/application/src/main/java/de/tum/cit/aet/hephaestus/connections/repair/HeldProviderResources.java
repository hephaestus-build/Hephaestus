package de.tum.cit.aet.hephaestus.connections.repair;

import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.CredentialBundle;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationRef;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig.FigmaConfig;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig.GitLabConfig;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig.OutlineConfig;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig.SlackConfig;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter.Resource;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter.ResourceType;
import de.tum.cit.aet.hephaestus.connections.webhook.OutlineDeliveryUrl;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import de.tum.cit.aet.hephaestus.platform.web.PublicApiUrls;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * What a stored configuration holds at its provider. It needs no provider client, so a server records what it leaves
 * behind also while the integration is switched off.
 */
final class HeldProviderResources {
    private static final String SLACK_ORIGIN = "https://slack.com";

    private HeldProviderResources() {}

    static List<Resource> of(
            IntegrationRef ref, ConnectionConfig config, @Nullable CredentialBundle credential, PublicApiUrls urls) {
        return switch (config) {
            case GitHubAppConfig installation -> installation(ref, installation);
            case GitLabConfig gitlab -> hooks(ref, gitlab);
            case OutlineConfig outline -> subscription(ref, outline, urls);
            case SlackConfig slack -> bot(ref, slack, credential);
            case GitHubPatConfig _, FigmaConfig _ -> List.of();
        };
    }

    private static List<Resource> installation(IntegrationRef ref, GitHubAppConfig installation) {
        if (installation.installationId() == null) return List.of();
        return List.of(new Resource(
                ref.kind(),
                ScmOrigin.of(installation.serverUrl()).orElseThrow(),
                ResourceType.INSTALLATION,
                installation.appId() == null
                                || (ref.instanceKey() != null
                                        && !ref.instanceKey()
                                                .equals(installation
                                                        .installationId()
                                                        .toString()))
                        ? "*"
                        : installation.appId().toString(),
                installation.installationId().toString(),
                null));
    }

    private static List<Resource> hooks(IntegrationRef ref, GitLabConfig gitlab) {
        String origin = ScmOrigin.of(gitlab.serverUrl()).orElseThrow();
        if (gitlab.gitlabWebhookId() == null) {
            return gitlab.projectHooks().stream()
                    .map(hook -> new Resource(
                            ref.kind(),
                            origin,
                            ResourceType.PROJECT_HOOK,
                            ProviderResourceAdapter.gitLabProjectParent(gitlab.gitlabGroupId(), hook.projectId()),
                            Long.toString(hook.hookId()),
                            gitlab.webhookOwnershipHash()))
                    .toList();
        }
        return List.of(new Resource(
                ref.kind(),
                origin,
                ResourceType.GROUP_HOOK,
                gitlab.gitlabGroupId().toString(),
                gitlab.gitlabWebhookId().toString(),
                gitlab.webhookOwnershipHash()));
    }

    private static List<Resource> subscription(IntegrationRef ref, OutlineConfig outline, PublicApiUrls urls) {
        if (outline.webhookSubscriptionId() == null || outline.serverUrl() == null) return List.of();
        String route = outline.webhookRoute();
        String hash = route != null && route.indexOf('/') > 0
                ? ProviderResourceAdapter.fingerprint(
                        OutlineDeliveryUrl.of(urls, route).value())
                : null;
        return List.of(new Resource(
                ref.kind(),
                ScmOrigin.of(outline.serverUrl()).orElseThrow(),
                ResourceType.SUBSCRIPTION,
                "",
                outline.webhookSubscriptionId(),
                hash));
    }

    private static List<Resource> bot(IntegrationRef ref, SlackConfig slack, @Nullable CredentialBundle credential) {
        if (slack.teamId() == null) return List.of();
        List<Resource> identities = new ArrayList<>();
        // Older installations with no recorded bot user conservatively fence the entire team until admin confirmation.
        String botUser = slack.botUserId() == null ? "*" : slack.botUserId();
        identities.add(new Resource(ref.kind(), SLACK_ORIGIN, ResourceType.BOT_USER, slack.teamId(), botUser, null));
        String tokenFingerprint = credential instanceof BearerToken bearer
                ? ProviderResourceAdapter.slackTokenFingerprint(bearer.token())
                : slack.botTokenFingerprint();
        if (tokenFingerprint != null) {
            identities.add(new Resource(
                    ref.kind(),
                    SLACK_ORIGIN,
                    ResourceType.BOT_TOKEN,
                    slack.teamId() + "/" + botUser,
                    tokenFingerprint,
                    null));
        }
        return List.copyOf(identities);
    }
}
