package de.tum.cit.aet.hephaestus.context.integrations.github.connections.installation;

import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.NonNull;

@Schema(description = "The workspace that now uses this installation")
public record GitHubInstallationClaimDTO(@NonNull String workspaceSlug) {}
