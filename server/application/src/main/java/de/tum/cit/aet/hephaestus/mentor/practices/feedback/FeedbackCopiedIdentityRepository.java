package de.tum.cit.aet.hephaestus.mentor.practices.feedback;

import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

interface FeedbackCopiedIdentityRepository extends JpaRepository<FeedbackCopiedIdentity, Long> {
    List<FeedbackCopiedIdentity> findByWorkspaceIdAndFeedbackIdInOrderById(
            long workspaceId, Collection<UUID> feedbackIds);
}
