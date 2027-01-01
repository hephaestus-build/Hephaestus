package de.tum.cit.aet.hephaestus.mentoring.feedback;

import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.transaction.annotation.Transactional;

@Transactional(readOnly = true)
interface FeedbackCopiedIdentityRepository extends JpaRepository<FeedbackCopiedIdentity, Long> {
    List<FeedbackCopiedIdentity> findByWorkspaceIdAndFeedbackIdInOrderById(
            long workspaceId, Collection<UUID> feedbackIds);
}
