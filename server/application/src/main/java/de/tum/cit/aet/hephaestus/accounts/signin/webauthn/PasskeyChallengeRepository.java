package de.tum.cit.aet.hephaestus.accounts.signin.webauthn;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@WorkspaceAgnostic("Passkeys belong to accounts, not workspaces")
@Transactional(readOnly = true)
public interface PasskeyChallengeRepository extends JpaRepository<PasskeyChallenge, UUID> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query(
            "SELECT c FROM PasskeyChallenge c WHERE c.id = :id AND c.account.id IS NOT DISTINCT FROM :accountId AND c.tokenId = :tokenId AND c.purpose = :purpose AND c.expiresAt > :now")
    Optional<PasskeyChallenge> consumeCandidate(
            UUID id, @Nullable Long accountId, UUID tokenId, String purpose, Instant now);

    @Transactional(propagation = Propagation.MANDATORY)
    void deleteByAccountId(Long accountId);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query("DELETE FROM PasskeyChallenge c WHERE c.expiresAt < :now")
    void deleteByExpiresAtBefore(Instant now);
}
