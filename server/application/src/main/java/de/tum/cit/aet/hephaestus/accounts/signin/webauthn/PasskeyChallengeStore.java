package de.tum.cit.aet.hephaestus.accounts.signin.webauthn;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Clock;
import java.time.Duration;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class PasskeyChallengeStore {
    static final Duration LIFETIME = Duration.ofMinutes(5);

    private final PasskeyChallengeRepository challenges;
    private final PasskeyJson json;
    private final Clock clock;

    @Transactional
    public PasskeyService.PasskeyOptionsDTO issue(
            @Nullable Account account, UUID binding, String purpose, Object options) {
        challenges.deleteByExpiresAtBefore(clock.instant());
        PasskeyChallenge challenge = challenges.save(new PasskeyChallenge(
                account, binding, purpose, json.write(options), clock.instant().plus(LIFETIME)));
        return new PasskeyService.PasskeyOptionsDTO(challenge.getId(), challenge.getOptionsJson());
    }

    @Transactional
    public void discard(Long accountId) {
        challenges.deleteByAccountId(accountId);
    }

    /** Call this outside a transaction. Then the consumption commits even when the subsequent assertion is invalid. */
    @Transactional
    public String consume(UUID id, @Nullable Long accountId, UUID tokenId, String purpose) {
        PasskeyChallenge challenge = challenges
                .consumeCandidate(id, accountId, tokenId, purpose, clock.instant())
                .orElseThrow(PasskeyRequiredException::new);
        String options = challenge.getOptionsJson();
        challenges.delete(challenge);
        challenges.flush();
        return options;
    }
}
