package de.tum.cit.aet.hephaestus.organizations.workspaces.host;

import de.tum.cit.aet.hephaestus.accounts.account.spi.AccountIssuanceHolds.IssuanceHold;
import de.tum.cit.aet.hephaestus.accounts.account.spi.AccountIssuanceHolds;
import de.tum.cit.aet.hephaestus.accounts.sessions.spi.HostSessions;
import de.tum.cit.aet.hephaestus.organizations.workspaces.host.dto.HostSessionDTO;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.runtime.time.ControlledClock;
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
        return switch (outcome) {
            case Outcome.Opened opened -> Optional.of(opened.session());
            case Outcome.Pending _ -> Optional.empty();
            case Outcome.Unavailable _ -> throw HostPairingRefusedException.unavailable();
            case null -> throw HostPairingRefusedException.unavailable();
        };
    }

    /** Exactly one of: the opened session, still waiting for approval, or unavailable (a 404). */
    private sealed interface Outcome {
        record Opened(HostSessionDTO session) implements Outcome {}

        record Pending() implements Outcome {}

        record Unavailable() implements Outcome {}
    }

    private Outcome redeemInTransaction(
            UUID pairingId, @Nullable String verifier, @Nullable HttpServletRequest request) {
        var candidate = pairings.findLiveForRedemption(pairingId, now()).orElse(null);
        if (candidate == null) return new Outcome.Unavailable();
        if (!matches(verifier, candidate.codeChallenge())) {
            if (candidate.status() == HostPairing.Status.APPROVED) pairings.refuseApproved(pairingId);
            return new Outcome.Unavailable();
        }
        if (candidate.status() == HostPairing.Status.PENDING) return new Outcome.Pending();

        long accountId = Objects.requireNonNull(candidate.accountId());
        // Account first and without waiting: an erasure can hold the account before it deletes this row.
        var hold = accounts.tryHoldForIssuance(accountId);
        if (hold == IssuanceHold.BUSY) throw HostPairingRefusedException.busy();
        var pairing = pairings.lockForRedemption(pairingId).orElse(null);
        if (pairing == null) return new Outcome.Unavailable();
        if (hold != IssuanceHold.HELD) {
            pairings.delete(pairing);
            return new Outcome.Unavailable();
        }
        if (!pairing.getExpiresAt().isAfter(now())) return new Outcome.Unavailable();
        var opened = sessions.open(accountId, pairing.getClientKind(), pairing.getDeviceLabel(), request);
        if (opened.isEmpty()) {
            pairings.delete(pairing);
            return new Outcome.Unavailable();
        }
        pairings.delete(pairing);
        var tokens = opened.get();
        return new Outcome.Opened(new HostSessionDTO(
                tokens.accessToken(), tokens.accessTokenExpiresAt(), tokens.refreshToken(), tokens.sessionExpiresAt()));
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
