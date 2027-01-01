package de.tum.cit.aet.hephaestus.accounts.identities.provider;

import de.tum.cit.aet.hephaestus.accounts.identities.apps.WorkspaceApps.Registration;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.ServerAddress;
import de.tum.cit.aet.hephaestus.platform.security.SystemSecrets;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
@ConditionalOnServerRole
@RequiredArgsConstructor
@NamedInterface("login-providers")
@Transactional(propagation = Propagation.MANDATORY)
public class AppCredentials {
    private final JdbcClient jdbc;
    private final SystemSecrets secrets;

    public Optional<Long> server(
            long organizationId, long workspaceId, IntegrationKind kind, UUID appId, String origin) {
        return candidate(organizationId, workspaceId, kind, Objects.requireNonNull(appId))
                .filter(row -> ServerAddress.same(row.serverUrl(), origin))
                .map(Candidate::serverId);
    }

    private static final String SCOPE = """
                FROM integration_server s
                JOIN integration_app a ON
                    (a.organization_id=s.organization_id AND a.server_id=s.id AND
                        (a.workspace_id=:workspaceId OR (a.workspace_id IS NULL AND s.workspace_id IS NULL)))
                    OR (a.organization_id IS NULL AND a.id=s.installation_app_id AND s.workspace_id IS NULL)
                WHERE s.organization_id=:organizationId AND s.organization_id=current_organization()
                    AND (s.workspace_id IS NULL OR s.workspace_id=:workspaceId)
                    AND a.disabled_at IS NULL
                    AND NOT EXISTS (SELECT FROM login_provider p WHERE p.app_id=a.id)
                """;

    public boolean available(long organizationId, long workspaceId, UUID appId) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 " + SCOPE + " AND a.id=:appId)")
                .param("organizationId", organizationId)
                .param("workspaceId", workspaceId)
                .param("appId", appId)
                .query(Boolean.class)
                .single();
    }

    private Optional<Candidate> candidate(
            long organizationId, long workspaceId, IntegrationKind kind, @Nullable UUID appId) {
        var candidates = jdbc.sql("""
                SELECT DISTINCT a.id, s.id AS server_id, s.server_url, a.client_id, a.client_secret, a.scopes, a.native_app_id, a.workspace_id IS NULL AS shared, a.organization_id IS NULL AS offered
                """ + SCOPE + """
                    AND s.type=:kind
                    AND (CAST(:appId AS uuid) IS NULL OR a.id=:appId)
                ORDER BY shared, offered
                FETCH FIRST 1 ROW WITH TIES
                """)
                .param("organizationId", organizationId)
                .param("workspaceId", workspaceId)
                .param("kind", kind.name())
                .param("appId", appId)
                .query(Candidate.class)
                .list();
        return candidates.size() == 1 ? Optional.of(candidates.getFirst()) : Optional.empty();
    }

    public Optional<Registration> registration(
            long organizationId, long workspaceId, IntegrationKind kind, @Nullable UUID appId) {
        return candidate(organizationId, workspaceId, kind, appId)
                .map(app -> new Registration(
                        app.id(),
                        app.clientId(),
                        secrets.openText(app.clientSecret(), IntegrationApp.secretBinding(app.id())),
                        app.scopes(),
                        app.nativeAppId()));
    }

    private record Candidate(
            UUID id,
            long serverId,
            String serverUrl,
            String clientId,
            String clientSecret,
            String scopes,
            @Nullable String nativeAppId) {
        @Override
        public String toString() {
            return "Candidate[id=" + id + "]";
        }
    }
}
