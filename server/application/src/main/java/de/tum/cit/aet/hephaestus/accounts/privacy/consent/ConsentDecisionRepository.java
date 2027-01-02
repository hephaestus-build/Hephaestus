package de.tum.cit.aet.hephaestus.accounts.privacy.consent;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

@WorkspaceAgnostic("Consent decisions belong to an account, not a workspace")
@Transactional(readOnly = true)
interface ConsentDecisionRepository extends JpaRepository<ConsentDecision, Long> {
    Optional<ConsentDecision> findFirstByAccountIdAndPurposeOrderByOccurredAtDescIdDesc(
            Long accountId, ConsentDecision.Purpose purpose);

    /**
     * The terms of use, for one version of the wording. The research half is decided in
     * {@link ConsentService} from the same latest-decision lookup that decides whether research is
     * authorised, so the two can never answer differently about the same row.
     */
    @Query(value = """
                SELECT EXISTS (
                    SELECT FROM consent_decision
                    WHERE account_id = :accountId AND notice_version = :noticeVersion
                      AND purpose = 'TERMS_ACCEPTANCE' AND granted
                )
                """, nativeQuery = true)
    boolean hasAcceptedTerms(@Param("accountId") Long accountId, @Param("noticeVersion") String noticeVersion);
}
