package de.tum.cit.aet.hephaestus.architecture;

import java.util.Set;

final class AnonymousEndpointAllowlist {
    static final Set<String> HANDLERS = Set.of(
            "PublicActivityController.getPublicActivity",
            "PublicActivityController.getPublicActivityPerson",
            "PublicActivityController.getPublicActivityPersonWork",
            "PublicUsageController.getPublicUsage",
            "BrowserFaultsController.report",
            "ContributorController.listGlobalContributors",
            "WorkspaceCreationController.getProviders",
            "EmailUnsubscribeController.unsubscribe",
            "AuthBeginController.begin",
            "AuthBeginController.beginClient",
            "WellKnownController.jwks",
            "ProvenanceKeysController.keys",
            "WebAppDiscoveryController.instanceMetadata",
            "WebAppDiscoveryController.securityTxt",
            // A person has no session before the sign-in. Both steps need the CSRF token and spend a network budget.
            // The first names no account.
            // The second opens one only after a signed answer to a challenge of this browser.
            "PasskeySignInController.options",
            "PasskeySignInController.signIn",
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
            "WebhookController.ingest",
            "IdentityProviderDiscoveryController.list",
            "HostPairingController.create",
            "HostPairingController.redeem",
            "HostSessionController.refresh",
            "HostSessionController.logout");

    private AnonymousEndpointAllowlist() {}
}
