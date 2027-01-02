package de.tum.cit.aet.hephaestus.accounts.identities.provider;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NonNull;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@ConditionalOnServerRole
@RequiredArgsConstructor
public class InstallationApps {
    private final JdbcClient jdbc;

    public record InstallationAppDTO(
            @NonNull UUID id,
            @NonNull String kind,
            @NonNull String serverUrl,
            @NonNull String clientId,
            @NonNull Boolean enabled,
            @NonNull Boolean allowed) {}

    public List<InstallationAppDTO> list() {
        return jdbc.sql("""
                SELECT a.id, a.type AS kind, a.server_url, a.client_id, a.disabled_at IS NULL AS enabled,
                    s.id IS NOT NULL AS allowed
                FROM integration_app a LEFT JOIN integration_server s ON s.installation_app_id=a.id
                    AND s.organization_id=current_organization() AND s.workspace_id IS NULL
                WHERE a.organization_id IS NULL AND (a.disabled_at IS NULL OR s.id IS NOT NULL)
                ORDER BY a.type,a.server_url,a.client_id,a.id
                """).query(InstallationAppDTO.class).list().stream()
                .map(Objects::requireNonNull)
                .toList();
    }

    boolean allow(long server, UUID id) {
        return jdbc.sql("""
                UPDATE integration_server SET installation_app_id=:id
                WHERE id=:server AND organization_id=current_organization() AND workspace_id IS NULL
                    AND (installation_app_id IS NULL OR installation_app_id=:id)
                    AND EXISTS (SELECT FROM integration_app WHERE id=:id AND disabled_at IS NULL)
                """).param("server", server).param("id", id).update() == 1;
    }

    boolean withdraw(UUID id) {
        return jdbc.sql("""
                UPDATE integration_server SET installation_app_id=NULL
                WHERE organization_id=current_organization() AND workspace_id IS NULL AND installation_app_id=?
                """).param(id).update() == 1;
    }
}
