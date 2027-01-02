package de.tum.cit.aet.hephaestus.context.integrations.figma.connections.connection;

import de.tum.cit.aet.hephaestus.context.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.OAuthToken;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.FigmaApi;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.connection.FigmaMemberAccess.Grant;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.connection.FigmaMemberAccess.Member;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.connection.FigmaMemberAccess.Revision;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@ConditionalOnServerRole
@RequiredArgsConstructor
class FigmaGrantRepository {
    private final JdbcClient jdbc;

    private final CredentialBundleConverter cipher;

    record Binding(long server, long lifecycle, UUID app) {}

    Optional<Binding> binding(long workspace, long connection) {
        return jdbc.sql("""
                SELECT server_id,lifecycle_generation,app_id FROM active_connection
                 WHERE workspace_id=? AND connection_id=? AND kind='FIGMA' AND app_id IS NOT NULL
                """)
                .params(workspace, connection)
                .query((row, index) -> new Binding(row.getLong(1), row.getLong(2), row.getObject(3, UUID.class)))
                .optional();
    }

    void start(Member member, String stateHash, Instant expiresAt) {
        jdbc.sql("""
                    INSERT INTO figma.member_grant AS g (id,workspace_id,connection_id,identity_id,app_id,lifecycle,revision,state_hash,state_expires_at)
                    VALUES (?,?,?,?,?,?,1,?,?)
                    ON CONFLICT (workspace_id,connection_id,identity_id) DO UPDATE SET
                    app_id=excluded.app_id,lifecycle=excluded.lifecycle,revision=g.revision+1,
                    state_hash=excluded.state_hash,state_expires_at=excluded.state_expires_at,
                    renewing_until=NULL,credentials_encrypted=NULL,key_version=NULL
                    """)
                .params(
                        UUID.randomUUID(),
                        member.workspace(),
                        member.connection(),
                        member.identity(),
                        member.app(),
                        member.lifecycle(),
                        stateHash,
                        Timestamp.from(expiresAt))
                .update();
        jdbc.sql("DELETE FROM figma.file_access WHERE workspace_id=? AND connection_id=? AND identity_id=?")
                .params(member.workspace(), member.connection(), member.identity())
                .update();
    }

    Optional<Revision> consume(Member member, String stateHash) {
        return jdbc.sql("""
                UPDATE figma.member_grant SET state_hash=NULL,state_expires_at=NULL,revision=revision+1
                WHERE workspace_id=? AND connection_id=? AND identity_id=? AND lifecycle=? AND app_id=?
                AND state_hash=? AND state_expires_at>statement_timestamp() RETURNING id,revision
                """)
                .params(
                        member.workspace(),
                        member.connection(),
                        member.identity(),
                        member.lifecycle(),
                        member.app(),
                        stateHash)
                .query((row, index) -> new Revision(row.getObject(1, UUID.class), row.getLong(2)))
                .optional();
    }

    int save(Member member, Revision revision, OAuthToken grant) {
        return jdbc.sql("""
                    UPDATE figma.member_grant SET credentials_encrypted=?,key_version=?,renewing_until=NULL,revision=revision+1
                    WHERE workspace_id=? AND connection_id=? AND identity_id=? AND lifecycle=? AND app_id=? AND id=? AND revision=?
                    """)
                .params(
                        cipher.encrypt(grant, member.context()),
                        cipher.activeKeyVersion(),
                        member.workspace(),
                        member.connection(),
                        member.identity(),
                        member.lifecycle(),
                        member.app(),
                        revision.id(),
                        revision.number())
                .update();
    }

    void revoke(Member member) {
        jdbc.sql("DELETE FROM figma.member_grant WHERE workspace_id=? AND connection_id=? AND identity_id=?")
                .params(member.workspace(), member.connection(), member.identity())
                .update();
    }

    Optional<Grant> grant(Member member) {
        return jdbc.sql("""
                SELECT revision,credentials_encrypted,key_version,id FROM figma.member_grant
                WHERE workspace_id=? AND connection_id=? AND identity_id=? AND lifecycle=? AND app_id=? AND credentials_encrypted IS NOT NULL
                """)
                .params(member.workspace(), member.connection(), member.identity(), member.lifecycle(), member.app())
                .query((row, index) ->
                        new Grant(new Revision(row.getObject(4, UUID.class), row.getLong(1)), (OAuthToken)
                                cipher.decrypt(row.getBytes(2), member.context(), row.getInt(3))))
                .optional();
    }

    int claim(Member member, Revision revision) {
        return jdbc.sql("""
                UPDATE figma.member_grant SET renewing_until=statement_timestamp()+interval '2 minutes',revision=revision+1
                WHERE workspace_id=? AND connection_id=? AND identity_id=? AND lifecycle=? AND id=? AND revision=?
                AND (renewing_until IS NULL OR renewing_until<statement_timestamp())
                """)
                .params(
                        member.workspace(),
                        member.connection(),
                        member.identity(),
                        member.lifecycle(),
                        revision.id(),
                        revision.number())
                .update();
    }

    boolean confirm(Member member, Revision revision, String key, boolean confirmed, boolean include) {
        var held = jdbc.sql("""
                    SELECT id FROM figma.member_grant WHERE workspace_id=? AND connection_id=? AND identity_id=?
                    AND app_id=? AND lifecycle=? AND id=? AND revision=? FOR SHARE
                    """)
                .params(
                        member.workspace(),
                        member.connection(),
                        member.identity(),
                        member.app(),
                        member.lifecycle(),
                        revision.id(),
                        revision.number())
                .query(UUID.class)
                .optional();
        if (held.isEmpty()) return false;
        var file = jdbc.sql("""
                    SELECT f.item_id FROM figma.file f JOIN item i ON i.workspace_id=f.workspace_id AND i.id=f.item_id
                    JOIN figma.selection s ON s.workspace_id=f.workspace_id AND s.connection_id=f.connection_id AND s.id=f.selection_id
                    WHERE f.workspace_id=? AND f.connection_id=? AND i.server_id=? AND i.native_id=? AND NOT s.workspace_visible FOR SHARE OF f
                    """)
                .params(member.workspace(), member.connection(), member.server(), FigmaApi.key(key))
                .query(Long.class)
                .optional();
        if (file.isEmpty()) return false;
        if (!confirmed) {
            jdbc.sql(
                            "DELETE FROM figma.file_access WHERE workspace_id=? AND connection_id=? AND item_id=? AND identity_id=?")
                    .params(member.workspace(), member.connection(), file.orElseThrow(), member.identity())
                    .update();
            return false;
        }
        if (!include) {
            return jdbc.sql("""
                        SELECT 1 FROM figma.file_access
                         WHERE workspace_id=? AND connection_id=? AND item_id=? AND identity_id=? AND expires_at>statement_timestamp()
                        """)
                    .params(member.workspace(), member.connection(), file.orElseThrow(), member.identity())
                    .query(Integer.class)
                    .optional()
                    .isPresent();
        }
        return jdbc.sql("""
                    INSERT INTO figma.file_access(workspace_id,connection_id,item_id,identity_id,figma_user_id,expires_at)
                    VALUES (?,?,?,?,?,statement_timestamp()+interval '15 minutes')
                    ON CONFLICT (workspace_id,connection_id,item_id,figma_user_id) DO UPDATE SET
                      identity_id=excluded.identity_id,expires_at=excluded.expires_at
                    """)
                        .params(
                                member.workspace(),
                                member.connection(),
                                file.orElseThrow(),
                                member.identity(),
                                member.subject())
                        .update()
                == 1;
    }
}
