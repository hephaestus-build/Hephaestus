package de.tum.cit.aet.hephaestus.workspaces.spi;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import java.util.Optional;

/**
 * Reports which SCM/messaging integrations are reachable for workspace-creation flows.
 *
 * <p>No code outside a vendor's adapter reads the vendor's settings for this (workspace UI flags,
 * feature-flagged provider lists). The adapter implements this port; the workspace registry consumes
 * an aggregated {@code Map<IntegrationKind, WorkspaceProviderAvailability>} so it never has to
 * branch on a specific kind.
 *
 * <p>One impl per kind. Returning {@link Optional#empty()} means "this provider is not
 * available for workspace creation right now" — either disabled in config, missing
 * credentials, or feature-flagged off.
 */
public interface WorkspaceProviderAvailability {
    /** The integration kind this availability source describes. */
    IntegrationKind kind();

    /**
     * Vendor URL exposed to the workspace creation wizard, or empty if the provider
     * cannot be used for new workspaces. Consumed verbatim — wizard does not parse it.
     * GitHub App returns the installation URL; GitLab PAT returns the default server URL.
     */
    Optional<String> hintUrl();
}
