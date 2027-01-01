package de.tum.cit.aet.hephaestus.mentoring.settings;

import de.tum.cit.aet.hephaestus.reviews.spi.PracticeDeliveryStatus;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

/**
 * The transaction must have bound the workspace, or row security hides every row and refuses every write. Only
 * {@link #sending} answers without it.
 */
@Transactional(readOnly = true)
public interface FeedbackSettingsRepository extends JpaRepository<FeedbackSettings, Long> {
    Optional<FeedbackSettings> findByWorkspaceId(long workspaceId);

    /**
     * Whether a workspace sends feedback, under any owner, because the transaction of a person's request or of a board's
     * job cannot also bind the workspace. Empty when the workspace is gone. The database function raises an error for a
     * workspace that has no settings.
     */
    @Query(value = """
        SELECT s.delivery_status AS deliveryStatus, s.pause_count AS pauseCount
        FROM public.workspace_feedback_sending(:workspaceId) s
        """, nativeQuery = true)
    Optional<Sending> sending(@Param("workspaceId") long workspaceId);

    interface Sending {
        PracticeDeliveryStatus getDeliveryStatus();

        long getPauseCount();
    }
}
