package de.tum.cit.aet.hephaestus.mentor.practices.weeklydigest;

import de.tum.cit.aet.hephaestus.mentor.practices.feedback.Feedback;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

/** The reads of feedback and feedback copies that render a weekly digest written before the digest was retired. */
interface WeeklyDigestRepository extends Repository<Feedback, UUID> {

    /**
     * Feedback that reached the developer, by destination. On the work: delivered, or UNCONFIRMED, FAILED or REPLACED
     * after a copy appeared. In conversation: delivered. Practice page feedback never counts: DELIVERED there means the
     * developer already opened it.
     */
    String REACHED = """
        ((f.destination='ON_WORK' AND f.state IN ('DELIVERED','UNCONFIRMED','FAILED','REPLACED'))
          OR (f.destination='CONVERSATION' AND f.state='DELIVERED')) AND f.delivered_at IS NOT NULL
        """;

    @Query(value = """
        SELECT f.* FROM feedback f WHERE f.workspace_id=:workspaceId AND f.person_account_id=:accountId AND f.id IN (:ids)
          AND\s""" + REACHED, nativeQuery = true)
    List<Feedback> findReached(long workspaceId, long accountId, Collection<UUID> ids);

    /** The Hephaestus message each conversation feedback copy was shown in, once its receipt settled. */
    @Query(value = """
        SELECT c.feedback_id AS feedbackId,c.conversation_entry_id AS conversationEntryId FROM feedback_copy c
        WHERE c.workspace_id=:workspaceId AND c.feedback_id IN (:feedbackIds) AND c.kind='CHAT_TURN'
          AND c.conversation_entry_id IS NOT NULL
        ORDER BY c.position
        """, nativeQuery = true)
    List<ConversationCopy> conversationCopies(long workspaceId, Collection<UUID> feedbackIds);

    interface ConversationCopy {
        UUID getFeedbackId();

        UUID getConversationEntryId();
    }
}
