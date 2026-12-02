package de.tum.cit.aet.hephaestus.project;

import java.util.UUID;

/**
 * The team grant that a host request carries (ADR 0166), after rule 5 held for it at this request: the grant is open,
 * its account is active, and the account is a current member of the team and the workspace. A host route reads it as
 * its principal and takes its scope from it alone.
 */
public record HostGrantPrincipal(UUID grantId, long workspaceId, UUID teamId, long accountId, HostKind hostKind) {}
