package de.tum.cit.aet.hephaestus.accounts.signin.provider;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.WorkspaceApps;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.SystemSecrets;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class WorkspaceAppLookup implements WorkspaceApps {
    private final JdbcClient jdbc;
    private final SystemSecrets secrets;

    @Override
    public Optional<Registration> select(long workspaceId, IntegrationKind kind) {
        return registration(workspaceId, kind, null);
    }

    @Override
    public Optional<Registration> find(long workspaceId, IntegrationKind kind, UUID appId) {
        return registration(workspaceId, kind, Objects.requireNonNull(appId));
    }

    @Override
    public Optional<Long> server(long workspaceId, IntegrationKind kind, UUID appId, String origin) {
        return candidate(workspaceId, kind, Objects.requireNonNull(appId))
                .filter(row -> row.serverUrl().equals(origin))
                .map(Candidate::serverId);
    }

    private static final String SCOPE = """
                FROM workspace w
                JOIN integration_server s ON s.organization_id=w.organization_id
                    AND (s.workspace_id IS NULL OR s.workspace_id=w.id)
                JOIN integration_app a ON
                    (a.organization_id=w.organization_id AND a.server_id=s.id AND
                        (a.workspace_id=w.id OR (a.workspace_id IS NULL AND s.workspace_id IS NULL)))
                    OR (a.organization_id IS NULL AND a.id=s.installation_app_id AND s.workspace_id IS NULL)
                WHERE w.id=:workspaceId AND w.organization_id=current_organization() AND w.status='ACTIVE'
                    AND a.disabled_at IS NULL
                    AND NOT EXISTS (SELECT FROM login_provider p WHERE p.app_id=a.id)
                """;

    @Override
    public boolean available(long workspaceId, UUID appId) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 " + SCOPE + " AND a.id=:appId)")
                .param("workspaceId", workspaceId)
                .param("appId", appId)
                .query(Boolean.class)
                .single();
    }

    private Optional<Candidate> candidate(long workspaceId, IntegrationKind kind, @Nullable UUID appId) {
        var candidates = jdbc.sql("""
                SELECT DISTINCT a.id, s.id AS server_id, s.server_url, a.client_id, a.client_secret, a.scopes, a.native_app_id, a.workspace_id IS NULL AS shared, a.organization_id IS NULL AS offered
                """ + SCOPE + """
                    AND s.type=:kind
                    AND (CAST(:appId AS uuid) IS NULL OR a.id=:appId)
                ORDER BY shared, offered
                FETCH FIRST 1 ROW WITH TIES
                """)
                .param("workspaceId", workspaceId)
                .param("kind", kind.name())
                .param("appId", appId)
                .query(Candidate.class)
                .list();
        return candidates.size() == 1 ? Optional.of(candidates.getFirst()) : Optional.empty();
    }

    private Optional<Registration> registration(long workspaceId, IntegrationKind kind, @Nullable UUID appId) {
        return candidate(workspaceId, kind, appId)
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
