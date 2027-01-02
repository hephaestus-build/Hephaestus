package de.tum.cit.aet.hephaestus.accounts.identities.provider;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.ServerAddress;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@ConditionalOnServerRole
@RequiredArgsConstructor
class IntegrationAppRepository {
    private final JdbcClient jdbc;

    record Registered(UUID id, String kind, ServerAddress server, boolean enabled) {}

    List<Registered> registered(@Nullable Long organization, @Nullable Long workspace) {
        // A login provider owns its credentials. Its administrator changes them on the sign-in page.
        return jdbc
                .sql("""
            SELECT a.id,coalesce(a.type,s.type) AS kind,coalesce(a.server_url,s.server_url) AS server_url,
                   a.disabled_at IS NULL AS enabled
            FROM integration_app a
            LEFT JOIN integration_server s ON s.id=a.server_id AND s.organization_id=a.organization_id
            WHERE a.organization_id IS NOT DISTINCT FROM CAST(:organization AS bigint)
              AND a.workspace_id IS NOT DISTINCT FROM CAST(:workspace AS bigint)
              AND NOT EXISTS (SELECT FROM login_provider p WHERE p.app_id=a.id)
            ORDER BY kind,server_url,a.id
            """)
                .param("organization", organization)
                .param("workspace", workspace)
                .query((row, index) -> {
                    var kind = Objects.requireNonNull(row.getString("kind"));
                    return new Registered(
                            Objects.requireNonNull(row.getObject("id", UUID.class)),
                            kind,
                            ServerAddress.forProvider(kind, Objects.requireNonNull(row.getString("server_url"))),
                            row.getBoolean("enabled"));
                })
                .list()
                .stream()
                .map(Objects::requireNonNull)
                .toList();
    }

    record Dependents(long connections, long signIns, long linkedAccounts) {}

    /** What depends on the app, for an installation app in every organization. */
    Dependents dependents(UUID id) {
        return jdbc.sql("SELECT connections,sign_ins,linked_accounts FROM app_dependents(?)")
                .param(id)
                .query(Dependents.class)
                .single();
    }

    /** A new connection or sign-in method holds a key share of its app, so it waits for the removal and then fails. */
    void lockForRemoval(UUID id) {
        jdbc.sql("SELECT id FROM integration_app WHERE id=? FOR UPDATE")
                .param(id)
                .query(UUID.class)
                .single();
    }

    int eraseWorkspace(long workspace) {
        return jdbc.sql("DELETE FROM integration_app WHERE workspace_id=?")
                .param(workspace)
                .update();
    }

    /** Every app and sign-in method of an organization shares its one row of a server, whoever registers first. */
    long server(String kind, ServerAddress address) {
        String url = address.value();
        jdbc.sql("""
            INSERT INTO integration_server(organization_id,type,server_url,outline_origin)
            VALUES(current_organization(),:kind,:url,:origin)
            ON CONFLICT ON CONSTRAINT uq_integration_server DO NOTHING
            """)
                .param("kind", kind)
                .param("url", url)
                .param("origin", IdentityProvider.outlineOrigin(kind, url))
                .update();
        return jdbc.sql(
                        "SELECT id FROM integration_server WHERE organization_id=current_organization() AND type=:kind AND server_url=:url")
                .param("kind", kind)
                .param("url", url)
                .query(Long.class)
                .single();
    }
}
