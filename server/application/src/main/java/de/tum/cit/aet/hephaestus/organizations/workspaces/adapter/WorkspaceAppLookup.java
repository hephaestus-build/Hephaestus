package de.tum.cit.aet.hephaestus.organizations.workspaces.adapter;

import de.tum.cit.aet.hephaestus.accounts.identities.apps.AppRegistrations;
import de.tum.cit.aet.hephaestus.accounts.identities.apps.WorkspaceApps;
import de.tum.cit.aet.hephaestus.accounts.identities.provider.AppCredentials;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Hold the active workspace until the app lookup finishes. Suspension and purge take the same row for update. */
@Repository
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional
public class WorkspaceAppLookup implements WorkspaceApps, AppRegistrations.Locks {
    private final JdbcClient jdbc;
    private final AppCredentials credentials;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean holdForChange(@Nullable Long workspaceId) {
        // Serialize enabling and creating apps, including the first one when no app row exists yet.
        // A purge holds the workspace and then writes rows that name the organization, and FOR UPDATE would stop them.
        jdbc.sql("SELECT id FROM organization WHERE id=current_organization() FOR NO KEY UPDATE")
                .query(Long.class)
                .single();
        return workspaceId == null || holdActive(workspaceId).isPresent();
    }

    private Optional<Long> holdActive(long workspaceId) {
        return jdbc.sql("""
                SELECT organization_id FROM workspace
                WHERE id=? AND organization_id=current_organization() AND status='ACTIVE' FOR SHARE
                """).param(workspaceId).query(Long.class).optional();
    }

    @Override
    public Optional<Registration> select(long workspaceId, IntegrationKind kind) {
        return holdActive(workspaceId).flatMap(owner -> credentials.registration(owner, workspaceId, kind, null));
    }

    @Override
    public Optional<Registration> find(long workspaceId, IntegrationKind kind, UUID appId) {
        return holdActive(workspaceId)
                .flatMap(owner -> credentials.registration(owner, workspaceId, kind, Objects.requireNonNull(appId)));
    }

    @Override
    public Optional<Long> server(long workspaceId, IntegrationKind kind, UUID appId, String origin) {
        return holdActive(workspaceId).flatMap(owner -> credentials.server(owner, workspaceId, kind, appId, origin));
    }

    @Override
    public boolean available(long workspaceId, UUID appId) {
        return holdActive(workspaceId)
                .filter(owner -> credentials.available(owner, workspaceId, appId))
                .isPresent();
    }
}
