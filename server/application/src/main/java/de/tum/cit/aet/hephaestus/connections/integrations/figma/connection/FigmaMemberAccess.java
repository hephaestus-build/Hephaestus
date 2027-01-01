package de.tum.cit.aet.hephaestus.connections.integrations.figma.connection;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.WorkspaceApps;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionService;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.connections.connection.encryption.EncryptionContext;
import de.tum.cit.aet.hephaestus.connections.integrations.CredentialBundle.OAuthToken;
import de.tum.cit.aet.hephaestus.connections.integrations.InstanceWebhooks;
import de.tum.cit.aet.hephaestus.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.connections.integrations.figma.FigmaApi;
import de.tum.cit.aet.hephaestus.connections.integrations.figma.FigmaMembers;
import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import de.tum.cit.aet.hephaestus.platform.web.ApplicationProperties;
import java.net.URI;
import java.sql.Timestamp;
import java.time.Clock;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
@ConditionalOnServerRole
record FigmaMemberAccess(
        AccountIdentityQuery links,
        ConnectionService connections,
        CredentialBundleConverter cipher,
        WorkspaceApps apps,
        FigmaOAuth oauth,
        JdbcClient jdbc,
        TransactionTemplate transactions,
        Clock clock,
        ApplicationProperties properties,
        InstanceWebhooks instance)
        implements FigmaMembers {
    private record Member(
            long workspace, long connection, long server, long identity, String subject, long lifecycle, UUID app) {
        EncryptionContext context() {
            return new EncryptionContext(
                    workspace,
                    "FIGMA",
                    connection + "/" + identity + "/" + lifecycle + "/" + app,
                    "figma.member_grant.credentials_encrypted");
        }
    }

    private Member member(Receiver receiver, long account) {
        var connection = connections
                .findInWorkspace(receiver.workspaceId(), receiver.connectionId())
                .filter(row -> row.getState() == ConnectionState.ACTIVE && row.getConfig() instanceof FigmaConfig)
                .orElseThrow(SecurityException::new);
        long server = Objects.requireNonNull(connection.getServerId());
        var link = links.activeLinksForAccount(account).stream()
                .filter(identity -> identity.providerId() == server
                        && identity.providerTeamId().isEmpty())
                .findFirst()
                .orElseThrow(() -> new InvalidInputException("Link your Figma account first."));
        return new Member(
                receiver.workspaceId(),
                receiver.connectionId(),
                server,
                link.identityId(),
                link.providerUserKey(),
                connection.getLifecycleGeneration(),
                ((FigmaConfig) connection.getConfig()).oauthAppId());
    }

    private void hold(Member member) {
        var identities = links.holdActiveLinks(member.server(), Set.of(member.subject()), "");
        if (!Objects.equals(identities.get(member.subject()), member.identity()))
            throw new SecurityException("Figma link changed");
        if (jdbc.sql(
                        "SELECT id FROM connection WHERE workspace_id=? AND id=? AND lifecycle_generation=? AND state='ACTIVE' FOR SHARE")
                .params(member.workspace(), member.connection(), member.lifecycle())
                .query(Long.class)
                .optional()
                .isEmpty()) throw new SecurityException("Figma connection changed");
    }

    private String redirect() {
        return OrganizationContext.publicAddress(URI.create(properties.webapp().url()))
                .resolve("/figma/access")
                .toASCIIString();
    }

    private WorkspaceApps.Registration registration(Member member) {
        return apps.find(member.workspace(), IntegrationKind.FIGMA, member.app())
                .orElseThrow(() -> new InvalidInputException("This workspace can no longer use the Figma app."));
    }

    URI start(Receiver receiver, long account) {
        var member = member(receiver, account);
        var app = registration(member);
        String state = UUID.randomUUID().toString();
        transactions.executeWithoutResult(status -> {
            hold(member);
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
                            CanonicalDigest.sha256Hex(state),
                            Timestamp.from(clock.instant().plusSeconds(600)))
                    .update();
            jdbc.sql("DELETE FROM figma.file_access WHERE workspace_id=? AND connection_id=? AND identity_id=?")
                    .params(member.workspace(), member.connection(), member.identity())
                    .update();
        });
        return oauth.authorize(app, redirect(), "current_user:read file_metadata:read", state);
    }

    void finish(Receiver receiver, long account, String state, String code) {
        var member = member(receiver, account);
        var revision = Objects.requireNonNull(transactions.execute(status -> jdbc.sql("""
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
                        CanonicalDigest.sha256Hex(state))
                .query((row, index) -> new Revision(row.getObject(1, UUID.class), row.getLong(2)))
                .optional()
                .orElseThrow(() -> new InvalidInputException("Start the Figma access check again."))));
        var grant = oauth.exchange(registration(member), redirect(), code);
        save(member, revision, grant);
    }

    private record Revision(UUID id, long number) {}

    private void save(Member member, Revision revision, OAuthToken grant) {
        if (!member.subject().equals(oauth.me(grant).id()))
            throw new InvalidInputException("Use the Figma account you linked.");
        transactions.executeWithoutResult(status -> {
            hold(member);
            int writes = jdbc.sql("""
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
            if (writes != 1) throw new SecurityException("Figma grant changed");
        });
    }

    void revoke(Receiver receiver, long account) {
        var member = member(receiver, account);
        transactions.executeWithoutResult(status -> jdbc.sql(
                        "DELETE FROM figma.member_grant WHERE workspace_id=? AND connection_id=? AND identity_id=?")
                .params(member.workspace(), member.connection(), member.identity())
                .update());
    }

    private record Grant(Revision revision, OAuthToken token) {}

    private Grant access(Member member) {
        var saved = Objects.requireNonNull(transactions.execute(status -> jdbc.sql("""
                SELECT revision,credentials_encrypted,key_version,id FROM figma.member_grant
                WHERE workspace_id=? AND connection_id=? AND identity_id=? AND lifecycle=? AND app_id=? AND credentials_encrypted IS NOT NULL
                """)
                .params(member.workspace(), member.connection(), member.identity(), member.lifecycle(), member.app())
                .query((row, index) ->
                        new Grant(new Revision(row.getObject(4, UUID.class), row.getLong(1)), (OAuthToken)
                                cipher.decrypt(row.getBytes(2), member.context(), row.getInt(3))))
                .optional()
                .orElseThrow(() -> new InvalidInputException("Allow access to Figma first."))));
        if (clock.instant().plusSeconds(60).isBefore(saved.token().expiresAt())) return saved;
        if (!instance.providerChangesAllowed()) throw new FigmaApi.Failure(FigmaApi.Reason.UNAVAILABLE);
        int claims = Objects.requireNonNull(transactions.execute(status -> jdbc.sql("""
                UPDATE figma.member_grant SET renewing_until=statement_timestamp()+interval '2 minutes',revision=revision+1
                WHERE workspace_id=? AND connection_id=? AND identity_id=? AND lifecycle=? AND id=? AND revision=?
                AND (renewing_until IS NULL OR renewing_until<statement_timestamp())
                """)
                .params(
                        member.workspace(),
                        member.connection(),
                        member.identity(),
                        member.lifecycle(),
                        saved.revision().id(),
                        saved.revision().number())
                .update()));
        if (claims != 1) throw new FigmaApi.Failure(FigmaApi.Reason.UNAVAILABLE);
        var next = oauth.refresh(registration(member), saved.token());
        save(member, new Revision(saved.revision().id(), saved.revision().number() + 1), next);
        return new Grant(new Revision(saved.revision().id(), saved.revision().number() + 2), next);
    }

    @Override
    public boolean stillAllowed(Receiver receiver, long account, String fileKey) {
        try {
            return confirm(receiver, account, fileKey, false);
        } catch (FigmaApi.Failure | InvalidInputException | SecurityException unavailable) {
            return false;
        }
    }

    boolean confirm(Receiver receiver, long account, String key, boolean include) {
        var member = member(receiver, account);
        var grant = access(member);
        boolean allowed;
        try {
            allowed = oauth.canRead(grant.token(), key);
        } catch (FigmaApi.Failure failed) {
            if (failed.reason() != FigmaApi.Reason.REFUSED && failed.reason() != FigmaApi.Reason.MISSING) throw failed;
            allowed = false;
        }
        boolean confirmed = allowed;
        return Boolean.TRUE.equals(transactions.execute(status -> {
            hold(member);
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
                            grant.revision().id(),
                            grant.revision().number())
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
                    INSERT INTO figma.file_access(workspace_id,connection_id,item_id,identity_id,reader_subject,expires_at)
                    VALUES (?,?,?,?,?,statement_timestamp()+interval '15 minutes')
                    ON CONFLICT (workspace_id,connection_id,item_id,reader_subject) DO UPDATE SET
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
        }));
    }
}
