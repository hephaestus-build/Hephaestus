package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import de.tum.cit.aet.hephaestus.reviews.requests.ReviewScopeMode;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

/** What {@link FeedbackGate} reads about the person before a session speaks. */
@Transactional(readOnly = true)
public interface FeedbackGateRepository extends Repository<ReviewFeedback, UUID> {

    @Query(value = """
        SELECT s.organization_on AND s.workspace_shared AS sharedOn,s.shared_off_count AS sharedTimesOff,
          r.repositories AS repositoryScope,r.people AS peopleScope,m.review_selected AS selected,NOT m.is_current AS departed,
          a.feedback_delivery_enabled AS deliveryEnabled
        FROM public.member_view m JOIN account_view a ON a.account_id=m.account_id
          CROSS JOIN LATERAL public.mentoring_switches(m.workspace_id, NULL) s
          CROSS JOIN LATERAL public.workspace_review_scope(m.workspace_id) r
        WHERE m.workspace_id=:workspaceId AND a.account_id=:developerId
        """, nativeQuery = true)
    Optional<PolicyRow> policy(@Param("workspaceId") long workspaceId, @Param("developerId") long developerId);

    interface PolicyRow {
        boolean getSharedOn();

        long getSharedTimesOff();

        ReviewScopeMode getRepositoryScope();

        ReviewScopeMode getPeopleScope();

        boolean getSelected();

        boolean getDeparted();

        boolean getDeliveryEnabled();
    }
}
