package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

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
          NOT m.is_current AS departed,a.feedback_delivery_enabled AS deliveryEnabled
        FROM public.member_view m JOIN account_view a ON a.account_id=m.account_id
          CROSS JOIN LATERAL public.mentoring_switches(m.workspace_id, NULL) s
        WHERE m.workspace_id=:workspaceId AND a.account_id=:developerId
        """, nativeQuery = true)
    Optional<PolicyRow> policy(@Param("workspaceId") long workspaceId, @Param("developerId") long developerId);

    interface PolicyRow {
        boolean getSharedOn();

        long getSharedTimesOff();

        boolean getDeparted();

        boolean getDeliveryEnabled();
    }
}
