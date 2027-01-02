package de.tum.cit.aet.hephaestus.accounts.signin.webauthn;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@WorkspaceAgnostic("Passkeys belong to accounts, not workspaces")
@Transactional(readOnly = true)
public interface PasskeyRecoveryCodeRepository extends JpaRepository<PasskeyRecoveryCode, String> {
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query("DELETE FROM PasskeyRecoveryCode c WHERE c.hash = :hash AND c.account.id = :accountId")
    int consume(String hash, Long accountId);

    @Transactional(propagation = Propagation.MANDATORY)
    void deleteByAccountId(Long accountId);
}
