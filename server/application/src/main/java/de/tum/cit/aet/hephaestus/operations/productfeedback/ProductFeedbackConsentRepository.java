package de.tum.cit.aet.hephaestus.operations.productfeedback;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

@WorkspaceAgnostic("A person's public-issue choices belong to their account, not to a workspace")
public interface ProductFeedbackConsentRepository extends JpaRepository<ProductFeedbackConsent, UUID> {
    Optional<ProductFeedbackConsent> findFirstByAccountIdOrderByCreatedAtDesc(long accountId);

    boolean existsByAccountIdAndMentionFalseAndCreatedAtAfter(long accountId, Instant after);

    void deleteAllByAccountId(long accountId);
}
