package de.tum.cit.aet.hephaestus.organizations.workspaces.host;

import de.tum.cit.aet.hephaestus.accounts.account.spi.AccountIssuanceHolds;
import de.tum.cit.aet.hephaestus.accounts.sessions.clientsession.InstalledClientKind;
import de.tum.cit.aet.hephaestus.organizations.workspaces.host.dto.HostPairingDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.host.dto.HostPairingRequestDTO;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.runtime.time.ControlledClock;
import de.tum.cit.aet.hephaestus.platform.web.ratelimit.BucketLimit;
import de.tum.cit.aet.hephaestus.platform.web.ratelimit.BucketResolver;
import io.github.bucket4j.Bucket;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Pairing an editor host (ADR 0175 rules 2, 3 and 8). The host asks for a request with its S256 challenge, its kind and
 * a device label, and gets a code. The host opens the request in the browser, where a signed-in member sees three
 * codes, picks the one the host shows and approves; or refuses. The approval names no workspace: redemption opens a session
 * for the member's account, and each host call names its workspace. A wrong pick ends the request and counts against the
 * member's attempt limit.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class HostPairingService {

    private static final Logger log = LoggerFactory.getLogger(HostPairingService.class);

    /** RFC 8628 § 6.1: no vowels, so no words, and no look-alike characters. */
    static final String CODE_ALPHABET = "BCDFGHJKLMNPQRSTVWXZ";

    static final int CODE_LENGTH = 8;

    /** The codes that the approval page shows: the host's code and two others. */
    static final int CHOICES = 3;

    static final Duration LIFETIME = Duration.ofMinutes(5);
    private static final int MAX_DRAWS = 10;

    /** Wrong picks an account may make before it waits; only a wrong pick keeps one. */
    static final BucketLimit ATTEMPTS = new BucketLimit(5, Duration.ofMinutes(15));

    private static final SecureRandom RANDOM = new SecureRandom();

    /** Any white space, a no-break space included, and the dash. */
    private static final Pattern SEPARATORS = Pattern.compile("[\\s\\p{Z}-]", Pattern.UNICODE_CHARACTER_CLASS);

    private final HostPairingRepository pairings;
    private final AccountIssuanceHolds accounts;
    private final BucketResolver buckets;
    private final TransactionTemplate transactions;
    private final Clock clock;

    /**
     * A new request with the host's code and two other codes for the approval page, all three distinct and in random
     * order. A code that another request holds, live or expired, is drawn again; a full code space is not plausible.
     */
    @Transactional
    public HostPairingDTO create(InstalledClientKind clientKind, String deviceLabel, String codeChallenge) {
        Instant createdAt = now();
        Instant expiresAt = createdAt.plus(LIFETIME);
        for (int draw = 0; draw < MAX_DRAWS; draw++) {
            UUID id = UUID.randomUUID();
            String code = newCode();
            String hash = hash(code);
            String shown = String.join(",", choicesWith(code));
            if (pairings.insertIfAbsent(
                            id, hash, shown, codeChallenge, clientKind.name(), deviceLabel, createdAt, expiresAt)
                    == 1) {
                return new HostPairingDTO(id, code, expiresAt);
            }
        }
        throw new IllegalStateException("No free pairing code after " + MAX_DRAWS + " draws");
    }

    /**
     * The pending request for the approval page: its three codes. A read is no guess, so it spends no attempt; it shows
     * nothing that approves the request.
     */
    @Transactional(readOnly = true)
    public HostPairingRequestDTO read(UUID pairingId) {
        var pairing = pairings.findPending(pairingId, now()).orElseThrow(HostPairingRefusedException::unavailable);
        return new HostPairingRequestDTO(
                pairing.getId(),
                pairing.getClientKind(),
                pairing.getDeviceLabel(),
                pairing.getCreatedAt(),
                pairing.getExpiresAt(),
                List.of(pairing.getCodeChoices().split(",")));
    }

    /** What one approval did, decided inside its transaction. */
    private enum Pick {
        APPROVED,
        /** The caller's own earlier approval, sent again: no guess, so it keeps no attempt. */
        REPEATED,
        /** A wrong code for this request, or a request that is not pending: it keeps the attempt. */
        WRONG
    }

    /**
     * Approves the pending request for the caller's account. The locks follow the order of redemption and of every
     * account writer: the account without waiting, then the request row (H1c I8). Only a caller who passes the hold can
     * end the request: a wrong pick then deletes it, in the same transaction, so a request allows one pick. A refusal
     * before the code is read gives the attempt back.
     */
    public void approve(UUID pairingId, String userCode, long accountId, UUID jti) {
        takeAttempt(accountId);
        String hash = codeHash(userCode);
        Pick pick;
        try {
            pick = Objects.requireNonNull(transactions.execute(status -> {
                holdAccount(accountId, jti);
                Instant now = now();
                if (pairings.approve(pairingId, hash, now, accountId) == 1) return Pick.APPROVED;
                if (pairings.isApprovedBy(pairingId, hash, accountId)) return Pick.REPEATED;
                // The update matched no row, so a request that is still pending got a wrong code: the pick ends it.
                pairings.refuse(pairingId, now);
                return Pick.WRONG;
            }));
        } catch (HostPairingRefusedException notACodeRefusal) {
            giveAttemptBack(accountId);
            throw notACodeRefusal;
        }
        if (pick != Pick.WRONG) giveAttemptBack(accountId);
        if (pick != Pick.APPROVED) throw HostPairingRefusedException.unavailable();
    }

    /**
     * Refuses the pending request by its id (RFC 8628 § 5.4). The caller's session is checked under the account
     * lock before the request row is touched. Refusal needs no code and spends no attempt.
     */
    @Transactional
    public void refuse(UUID pairingId, long accountId, UUID jti) {
        holdAccount(accountId, jti);
        if (pairings.refuse(pairingId, now()) != 1) throw HostPairingRefusedException.unavailable();
    }

    private void holdAccount(long accountId, UUID jti) {
        switch (accounts.tryHoldForIssuance(accountId, jti)) {
            case BUSY -> throw HostPairingRefusedException.busy();
            case ACCOUNT_NOT_ACTIVE -> throw HostPairingRefusedException.accountNotActive();
            case SESSION_ENDED -> throw HostPairingRefusedException.unavailable();
            case HELD -> {}
        }
    }

    /**
     * Takes one attempt before the code is read, so codes sent at once cannot all be read while the limit holds. A
     * store that cannot answer fails the request.
     */
    private void takeAttempt(long accountId) {
        var probe = attempts(accountId).tryConsumeAndReturnRemaining(1);
        if (!probe.isConsumed()) {
            // Rounded up, so a client that waits exactly this long finds the attempts refilled.
            throw HostPairingRefusedException.attemptLimit(
                    Duration.ofNanos(probe.getNanosToWaitForRefill()).toSeconds() + 1);
        }
    }

    /**
     * Only a wrong code keeps its attempt. The refund runs after the outcome is decided, and an approval may already be
     * committed, so a store that cannot answer costs the caller one attempt rather than turning that outcome into an
     * error.
     */
    private void giveAttemptBack(long accountId) {
        try {
            attempts(accountId).addTokens(1);
        } catch (RuntimeException storeUnavailable) {
            log.warn("Could not give a host pairing attempt back", storeUnavailable);
        }
    }

    private Bucket attempts(long accountId) {
        return buckets.resolve(attemptKey(accountId), ATTEMPTS.bucketConfiguration());
    }

    /** Keyed like the account buckets of the rate limits, so the account's erasure deletes it. */
    static String attemptKey(long accountId) {
        return "host-pairing-code:acct:" + accountId;
    }

    /** Wall time even in an evaluation, as for every session check. */
    private Instant now() {
        return ControlledClock.operationalClock(clock).instant();
    }

    /** The picked code, read in any case and with or without white space and the dash that the editor shows. */
    static String codeHash(String userCode) {
        return hash(SEPARATORS.matcher(userCode).replaceAll("").toUpperCase(Locale.ROOT));
    }

    /** The stored form of a user code: the lowercase hex SHA-256 of its UTF-8 bytes. Only hashes are kept. */
    static String hash(String secret) {
        return HexFormat.of().formatHex(sha256(secret));
    }

    static byte[] sha256(String secret) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(secret.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("Every Java runtime provides SHA-256", e);
        }
    }

    private static String newCode() {
        var code = new StringBuilder(CODE_LENGTH);
        for (int i = 0; i < CODE_LENGTH; i++) code.append(CODE_ALPHABET.charAt(RANDOM.nextInt(CODE_ALPHABET.length())));
        return code.toString();
    }

    /** The host's code and two other codes, all distinct, in random order. */
    private static List<String> choicesWith(String code) {
        var choices = new ArrayList<>(List.of(code));
        while (choices.size() < CHOICES) {
            String other = newCode();
            if (!choices.contains(other)) choices.add(other);
        }
        Collections.shuffle(choices, RANDOM);
        return choices;
    }
}
