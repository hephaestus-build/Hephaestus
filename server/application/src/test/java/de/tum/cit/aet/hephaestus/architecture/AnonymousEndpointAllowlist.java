package de.tum.cit.aet.hephaestus.architecture;

import java.util.Set;

final class AnonymousEndpointAllowlist {
    static final Set<String> HANDLERS = Set.of(
            "PublicActivityController.getPublicActivity",
            "PublicActivityController.getPublicActivityPerson",
            "PublicActivityController.getPublicActivityPersonWork",
            "PublicUsageController.getPublicUsage",
            "PublicUsageController.getPublicUsagePeriod",
            "BrowserFaultsController.report",
            "ContributorController.listGlobalContributors",
            "WorkspaceRegistryController.getProviders",
            "EmailUnsubscribeController.unsubscribe",
            "SlackInteractivityController.interactivity",
            "AuthBeginController.begin",
            "AuthBeginController.beginClient",
            "WellKnownController.jwks",
            "ProvenanceKeysController.keys",
            "WebAppDiscoveryController.instanceMetadata",
            "WebAppDiscoveryController.securityTxt",
            "ClientSessionController.configuration",
            "ClientSessionController.token",
            "ClientSessionController.refresh",
            "ClientSessionController.logout",
            "McpMetadataController.authorizationServer",
            "McpMetadataController.protectedResource",
            "McpAuthorizationController.authorize",
            "McpAuthorizationController.token",
            "DevLoginController.devLogin",
            "DevLoginController.devClientLogin",
            "OAuthCallbackController.callbackGet",
            "OAuthCallbackController.callbackPost",
            "WebhookController.ingest",
            "IdentityProviderDiscoveryController.list",
            "HostPairingController.create",
            "HostPairingController.redeem",
            "HostSessionController.refresh",
            "HostSessionController.logout",
            "GitLabConnectionWebhookController.ingest");

    private AnonymousEndpointAllowlist() {}
}
