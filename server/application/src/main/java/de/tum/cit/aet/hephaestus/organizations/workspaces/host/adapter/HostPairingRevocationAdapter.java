package de.tum.cit.aet.hephaestus.organizations.workspaces.host.adapter;

import de.tum.cit.aet.hephaestus.accounts.sessions.spi.AccountSessionRevocationContributor;
import de.tum.cit.aet.hephaestus.organizations.workspaces.host.HostPairingRepository;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Refuses the approved pairing requests of an account whose sessions all end, so no session can be redeemed after
 * sign-out, a block or a revocation (ADR 0166 rule 6). The host sessions themselves are client sessions, which the
 * revocation ends with the others. Erasure is {@link HostPairingPersonDataCatalog}'s.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class HostPairingRevocationAdapter implements AccountSessionRevocationContributor {
    private final HostPairingRepository pairings;

    @Override
    public void revokeAll(long accountId, Instant at) {
        pairings.deleteApprovedBy(accountId);
    }

    @Override
    public void revokeEditorHostSession(long accountId, Instant at) {
        pairings.deleteApprovedBy(accountId);
    }
}
