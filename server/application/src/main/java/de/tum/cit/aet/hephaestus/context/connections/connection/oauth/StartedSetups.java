package de.tum.cit.aet.hephaestus.context.connections.connection.oauth;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionAdminService;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionModeConflictException;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionStrategies;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionStrategy;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionStrategy.ConnectInitiation;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.MemberLocks;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceRoots;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import java.time.Clock;
import java.util.List;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The connections that an admin started at a provider and nobody finished. A provider answers only the browser and the
 * account that started one, so to continue is to start again in the place of the old one.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
class StartedSetups {
    private final OAuthStateNonceRepository nonces;
    private final OAuthStateProperties properties;
    private final ConnectionStrategies strategies;
    private final WorkspaceRoots workspaces;
    private final MemberLocks memberLocks;
    private final Clock clock;

    /** The newest attempt of each tool, unless it came to an end. */
    @Transactional(readOnly = true)
    public List<StartedSetupDTO> open(long workspaceId, long accountId) {
        return unfinished(workspaceId).stream()
                .map(started -> new StartedSetupDTO(
                        idOf(started),
                        IntegrationKind.fromName(started.getKind()).path(),
                        started.getIssuedAt(),
                        started.getIssuedAt().plus(properties.nonceRetention()),
                        Objects.equals(started.getActorAccountId(), accountId)))
                .toList();
    }

    /** Refuses the old address at the provider from now on, and gives the caller a new one. */
    @Transactional
    public ConnectInitiation.RedirectToVendor restart(long workspaceId, String setupId, long accountId) {
        var started = remove(workspaceId, setupId, accountId);
        var kind = IntegrationKind.fromName(started.getKind());
        var initiation = strategies
                .find(kind)
                .orElseThrow(() -> new ConnectionModeConflictException(kind.displayName()
                        + " is turned off on this instance. Ask your instance operator to turn it on."))
                .initiate(new ConnectionStrategy.InitiateRequest(workspaceId, kind, null, null, accountId));
        if (initiation instanceof ConnectInitiation.RedirectToVendor redirect) return redirect;
        throw new IllegalStateException(kind + " starts no connection at its provider");
    }

    @Transactional
    public void discard(long workspaceId, String setupId, long accountId) {
        remove(workspaceId, setupId, accountId);
    }

    /**
     * Also removes the earlier attempts of the same person, which would otherwise come back one by one. An attempt that
     * its callback uses now is no longer open, so the callback wins.
     */
    private OAuthStateNonce remove(long workspaceId, String setupId, long accountId) {
        workspaces.beginConnection(workspaceId);
        ConnectionAdminService.requireAdmin(memberLocks.holdAdmin(workspaceId, accountId));
        var started = unfinished(workspaceId).stream()
                .filter(open -> idOf(open).equals(setupId))
                .findFirst()
                .orElseThrow(() -> new EntityNotFoundException("Setup", setupId));
        if (nonces.deleteUnconsumed(started.getNonce(), workspaceId) == 0)
            throw new EntityNotFoundException("Setup", setupId);
        Long starter = started.getActorAccountId();
        if (starter != null)
            nonces.deleteEarlierUnconsumed(workspaceId, started.getKind(), starter, started.getIssuedAt());
        return started;
    }

    private List<OAuthStateNonce> unfinished(long workspaceId) {
        return nonces.findNewestUnconsumed(workspaceId, clock.instant().minus(properties.nonceRetention()));
    }

    /** The nonce itself is part of the signed state, so no answer names it. */
    private static String idOf(OAuthStateNonce started) {
        return CanonicalDigest.sha256Hex("started-setup:" + started.getNonce());
    }
}
