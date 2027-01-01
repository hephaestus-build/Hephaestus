package de.tum.cit.aet.hephaestus.operations.productfeedback;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@WorkspaceAgnostic("A person's public-issue choices belong to their account, not to a workspace")
@Transactional(readOnly = true)
public interface ProductFeedbackConsentRepository extends JpaRepository<ProductFeedbackConsent, UUID> {
    Optional<ProductFeedbackConsent> findFirstByAccountIdOrderByCreatedAtDesc(long accountId);

    boolean existsByAccountIdAndMentionFalseAndCreatedAtAfter(long accountId, Instant after);

    @Transactional(propagation = Propagation.MANDATORY)
    void deleteAllByAccountId(long accountId);
}
