package de.tum.cit.aet.hephaestus.workspaces.spi;

import de.tum.cit.aet.hephaestus.workspaces.RepositorySelection;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks.OrganizationHolder;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/** The source account that a workspace mirrors, and the organization it binds. */
public interface WorkspaceProviderAccounts {
    /** The source account that the workspace mirrors, and which of its repositories it monitors. */
    Optional<ProviderAccount> providerAccount(long workspaceId);

    /** The source identities of active teams, without handing workspace rows to a provider. */
    List<SourceAccount> activeSourceAccounts();

    record SourceAccount(long id, @Nullable String accountLogin) {}

    /** Whether any workspace binds the organization. */
    boolean organizationBound(long organizationId);

    /** The one workspace that binds the organization, unlocked and unchanged. */
    Optional<OrganizationHolder> findHolder(long organizationId);

    boolean bindsOrganization(long workspaceId, long organizationId);

    /** The active workspaces other than {@code workspaceId} that bind the organization. */
    long otherActiveWorkspacesOfOrganization(long organizationId, long workspaceId);

    /** When the workspace last finished a team sync that listed every team of its source account. */
    Optional<Instant> teamsSyncedAt(long workspaceId);

    record ProviderAccount(String accountLogin, @Nullable RepositorySelection repositorySelection) {}
}
