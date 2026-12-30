package de.tum.cit.aet.hephaestus.workspaces.spi;

import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/** The source account that a workspace mirrors, and the organization it binds. */
public interface WorkspaceProviderAccounts {
    /** The source account that the workspace mirrors, as stored now, never from an entity loaded before. */
    Optional<ProviderAccount> providerAccount(long workspaceId);

    /** The account of the designated roster. Other connections use their own verified root. */
    Optional<ProviderAccount> providerAccount(long workspaceId, long connectionId);

    Optional<Long> organizationId(long workspaceId, long connectionId);

    /** The source identities of active teams, without handing workspace rows to a provider. */
    List<SourceAccount> activeSourceAccounts();

    record SourceAccount(long id, @Nullable String accountLogin) {}

    /** Whether any workspace binds the organization. */
    boolean organizationBound(long organizationId);

    Optional<Long> organizationId(long workspaceId);

    boolean bindsOrganization(long workspaceId, long organizationId);

    /** The active workspaces other than {@code workspaceId} that bind the organization. */
    long otherActiveWorkspacesOfOrganization(long organizationId, long workspaceId);

    record ProviderAccount(String accountLogin) {}
}
