package de.tum.cit.aet.hephaestus.project;

import de.tum.cit.aet.hephaestus.core.ControlledClock;
import de.tum.cit.aet.hephaestus.core.auth.spi.AccountIssuanceHolds;
import de.tum.cit.aet.hephaestus.core.auth.spi.AccountIssuanceHolds.IssuanceHold;
import de.tum.cit.aet.hephaestus.core.auth.spi.HostSessions;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.project.dto.HostSessionDTO;
import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Exchanges an approved pairing and its verifier for an editor-host session (ADR 0175). The approver's account is held
 * first, without waiting, then the pairing row is locked; the session is opened and the pairing deleted in that one
 * transaction. A sign-out, a block or an erasure of the account therefore commits before the session exists, ends it,
 * or makes this answer busy.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
class HostPairingRedemption {

    private static final Pattern VERIFIER = Pattern.compile("[A-Za-z0-9._~-]{43,128}");
    private static final Base64.Encoder BASE64_URL = Base64.getUrlEncoder().withoutPadding();

    private final HostPairingRepository pairings;
    private final AccountIssuanceHolds accounts;
    private final HostSessions sessions;
    private final TransactionTemplate transactions;
    private final Clock clock;

    /** The session, or empty while the member has not approved the request. Anything else that fails is a 404. */
    Optional<HostSessionDTO> redeem(UUID pairingId, @Nullable String verifier, @Nullable HttpServletRequest request) {
        // A refusal deletes the approved row. Send the 404 after that delete has committed.
        var outcome = transactions.execute(status -> redeemInTransaction(pairingId, verifier, request));
        if (outcome == null || (outcome.session() == null && !outcome.pending())) {
            throw HostPairingRefusedException.unavailable();
        }
        return Optional.ofNullable(outcome.session());
    }

    private record Outcome(@Nullable HostSessionDTO session, boolean pending) {
        static final Outcome UNAVAILABLE = new Outcome(null, false);
        static final Outcome PENDING = new Outcome(null, true);
    }

    private Outcome redeemInTransaction(
            UUID pairingId, @Nullable String verifier, @Nullable HttpServletRequest request) {
        var candidate = pairings.findLiveForRedemption(pairingId, now()).orElse(null);
        if (candidate == null) return Outcome.UNAVAILABLE;
        if (!matches(verifier, candidate.codeChallenge())) {
            if (candidate.status() == HostPairing.Status.APPROVED) pairings.refuseApproved(pairingId);
            return Outcome.UNAVAILABLE;
        }
        if (candidate.status() == HostPairing.Status.PENDING) return Outcome.PENDING;

        long accountId = Objects.requireNonNull(candidate.accountId());
        // Account first and without waiting: an erasure can hold the account before it deletes this row.
        var hold = accounts.tryHoldForIssuance(accountId);
        if (hold == IssuanceHold.BUSY) throw HostPairingRefusedException.busy();
        var pairing = pairings.lockForRedemption(pairingId).orElse(null);
        if (pairing == null) return Outcome.UNAVAILABLE;
        if (hold != IssuanceHold.HELD) {
            pairings.delete(pairing);
            return Outcome.UNAVAILABLE;
        }
        if (!pairing.getExpiresAt().isAfter(now())) return Outcome.UNAVAILABLE;
        var opened = sessions.open(accountId, pairing.getClientKind(), pairing.getDeviceLabel(), request);
        if (opened.isEmpty()) {
            pairings.delete(pairing);
            return Outcome.UNAVAILABLE;
        }
        pairings.delete(pairing);
        var tokens = opened.get();
        return new Outcome(
                new HostSessionDTO(
                        tokens.accessToken(),
                        tokens.accessTokenExpiresAt(),
                        tokens.refreshToken(),
                        tokens.sessionExpiresAt()),
                false);
    }

    private static boolean matches(@Nullable String verifier, String challenge) {
        return verifier != null
                && VERIFIER.matcher(verifier).matches()
                && MessageDigest.isEqual(
                        BASE64_URL.encode(HostPairingService.sha256(verifier)),
                        challenge.getBytes(StandardCharsets.US_ASCII));
    }

    private Instant now() {
        return ControlledClock.operationalClock(clock).instant();
    }
}
