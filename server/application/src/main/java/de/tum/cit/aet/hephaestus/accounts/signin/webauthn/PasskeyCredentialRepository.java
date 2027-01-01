package de.tum.cit.aet.hephaestus.accounts.signin.webauthn;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@WorkspaceAgnostic("Passkeys belong to accounts, not workspaces")
@Transactional(readOnly = true)
public interface PasskeyCredentialRepository extends JpaRepository<PasskeyCredential, String> {
    @Query("SELECT c.account.id FROM PasskeyCredential c WHERE c.id = :id AND c.account.passkeyUserHandle = :handle")
    Optional<Long> owner(String id, String handle);

    List<PasskeyCredential> findByAccountId(Long accountId);

    @Transactional(propagation = Propagation.MANDATORY)
    void deleteByAccountId(Long accountId);
}
