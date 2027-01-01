package de.tum.cit.aet.hephaestus.context.integrations.figma.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identities.apps.WorkspaceApps;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLocks;
import de.tum.cit.aet.hephaestus.context.connections.connection.encryption.EncryptionContext;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.OAuthToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.InstanceWebhooks;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.FigmaApi;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.FigmaMembers;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.client.FigmaOAuth;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import de.tum.cit.aet.hephaestus.platform.web.ApplicationProperties;
import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import java.net.URI;
import java.time.Clock;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
@ConditionalOnServerRole
record FigmaMemberAccess(
        AccountIdentityQuery links,
        ConnectionLocks locks,
        WorkspaceApps apps,
        FigmaOAuth oauth,
        FigmaGrantRepository rows,
        TransactionTemplate transactions,
        Clock clock,
        ApplicationProperties properties,
        InstanceWebhooks instance)
        implements FigmaMembers {
    record Member(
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
        var connection = Objects.requireNonNull(
                        transactions.execute(status -> rows.binding(receiver.workspaceId(), receiver.connectionId())))
                .orElseThrow(SecurityException::new);
        long server = connection.server();
        var link = links.activeLinksForAccount(account).stream()
                .filter(identity -> identity.serverId() == server
                        && identity.providerTeamId().isEmpty())
                .findFirst()
                .orElseThrow(() -> new InvalidInputException("Link your Figma account first."));
        return new Member(
                receiver.workspaceId(),
                receiver.connectionId(),
                server,
                link.identityId(),
                link.providerUserKey(),
                connection.lifecycle(),
                connection.app());
    }

    private void hold(Member member) {
        var identities = links.holdActiveLinks(member.server(), Set.of(member.subject()), "");
        if (!Objects.equals(identities.get(member.subject()), member.identity()))
            throw new SecurityException("Figma link changed");
        if (!locks.shareActive(member.workspace(), member.connection())
                || rows.binding(member.workspace(), member.connection())
                        .filter(current -> current.server() == member.server()
                                && current.lifecycle() == member.lifecycle()
                                && current.app().equals(member.app()))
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
            rows.start(member, CanonicalDigest.sha256Hex(state), clock.instant().plusSeconds(600));
        });
        return oauth.authorize(app, redirect(), "current_user:read file_metadata:read", state);
    }

    void finish(Receiver receiver, long account, String state, String code) {
        var member = member(receiver, account);
        var revision = Objects.requireNonNull(
                        transactions.execute(status -> rows.consume(member, CanonicalDigest.sha256Hex(state))))
                .orElseThrow(() -> new InvalidInputException("Start the Figma access check again."));
        var grant = oauth.exchange(registration(member), redirect(), code);
        save(member, revision, grant);
    }

    record Revision(UUID id, long number) {}

    private void save(Member member, Revision revision, OAuthToken grant) {
        if (!member.subject().equals(oauth.me(grant).id()))
            throw new InvalidInputException("Use the Figma account you linked.");
        transactions.executeWithoutResult(status -> {
            hold(member);
            int writes = rows.save(member, revision, grant);
            if (writes != 1) throw new SecurityException("Figma grant changed");
        });
    }

    void revoke(Receiver receiver, long account) {
        var member = member(receiver, account);
        transactions.executeWithoutResult(status -> rows.revoke(member));
    }

    record Grant(Revision revision, OAuthToken token) {}

    private Grant access(Member member) {
        var saved = Objects.requireNonNull(transactions.execute(status -> rows.grant(member)))
                .orElseThrow(() -> new InvalidInputException("Allow access to Figma first."));
        if (clock.instant().plusSeconds(60).isBefore(saved.token().expiresAt())) return saved;
        if (!instance.providerChangesAllowed()) throw new FigmaApi.Failure(FigmaApi.Reason.UNAVAILABLE);
        int claims = Objects.requireNonNull(transactions.execute(status -> rows.claim(member, saved.revision())));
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
            return rows.confirm(member, grant.revision(), key, confirmed, include);
        }));
    }
}
