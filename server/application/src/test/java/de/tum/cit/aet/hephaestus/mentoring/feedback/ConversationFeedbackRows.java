package de.tum.cit.aet.hephaestus.mentoring.feedback;

import de.tum.cit.aet.hephaestus.mentoring.spi.FeedbackIds;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Conversation feedback stored by releases that prepared it before a question. The fixtures can keep a pending
 * write, a settled unknown write, or the receipt of a delivered answer.
 */
public final class ConversationFeedbackRows {

    private ConversationFeedbackRows() {}

    /**
     * Feedback the turn's running attempt claimed: the feedback is UNCONFIRMED and its CHAT_TURN copy is written by the
     * turn, on the database clock, after the attempt started.
     *
     * @param developerAccountId a member of the workspace, the owner of the turn's conversation
     * @return the feedback id
     */
    public static UUID claimedBy(
            JdbcTemplate jdbc, long workspaceId, long developerAccountId, UUID turnId, String body) {
        return claimedBy(jdbc, workspaceId, developerAccountId, turnId, body, UUID.randomUUID());
    }

    /** {@link #claimedBy(JdbcTemplate, long, long, UUID, String)} with the id the feedback gets. */
    public static UUID claimedBy(
            JdbcTemplate jdbc,
            long workspaceId,
            long developerAccountId,
            @Nullable UUID turnId,
            String body,
            UUID feedback) {
        feedback(jdbc, workspaceId, developerAccountId, body, feedback);
        copy(jdbc, workspaceId, turnId, feedback);
        return feedback;
    }

    private static void feedback(
            JdbcTemplate jdbc, long workspaceId, long developerAccountId, String body, UUID feedback) {
        long item = Objects.requireNonNull(jdbc.queryForObject(
                "INSERT INTO item(workspace_id,kind,source_tool,source_id,created_at) VALUES (?,'scm.pull_request','GITHUB',"
                        + "(SELECT COALESCE(max(source_id),0)+1 FROM item),now()) RETURNING id",
                Long.class,
                workspaceId));
        UUID review = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO review(id,workspace_id,item_id,item_kind,kind,item_version,origin,status,ordered_at,created_at,version_kind,"
                        + "audience) VALUES (?,?,?,(SELECT kind FROM item WHERE id=? AND workspace_id=?),'ITEM','v1','REQUEST','RUNNING',now(),now(),'ITEM_REVISION','PERSONAL')",
                review,
                workspaceId,
                item,
                item,
                workspaceId);
        feedback(jdbc, workspaceId, developerAccountId, body, feedback, review, item);
    }

    /**
     * Feedback that an answer in Slack showed, as the upgrade to the runtime leaves its copy: it names the reply and no
     * conversation.
     *
     * @param locator the reply, or the place after which it can be
     */
    public static UUID inSlack(
            JdbcTemplate jdbc, long workspaceId, long person, String body, String locator, boolean delivered) {
        UUID feedback = UUID.randomUUID();
        feedback(jdbc, workspaceId, person, body, feedback);
        UUID copy = UUID.randomUUID();
        // Only the upgrade writes this end state, so no update can reach it from a running write.
        jdbc.update("""
                INSERT INTO feedback_copy(id,workspace_id,feedback_id,kind,position,chat_state,chat_write_key,
                    chat_write_started_at,chat_posted_at,chat_readback,chat_last_error,stop_reason,chat_locator,created_at)
                SELECT ?,?,?,'CHAT_TURN',0,CASE WHEN posted THEN 'POSTED' ELSE 'WRITE_STARTED' END,?,
                    now(),CASE WHEN posted THEN now() END,CASE WHEN NOT posted THEN 'UNKNOWN' END,
                    CASE WHEN NOT posted THEN 'Slack did not confirm the answer.' END,
                    CASE WHEN NOT posted THEN 'DELIVERY_UNCONFIRMED' END,?,now()
                FROM (VALUES (CAST(? AS boolean))) AS answer(posted)
                """, copy, workspaceId, feedback, copy.toString(), locator, delivered);
        if (delivered) jdbc.update("""
                    UPDATE feedback SET state='DELIVERED', delivered_at=clock_timestamp(), stop_reason=NULL
                    WHERE workspace_id=? AND id=?
                    """, workspaceId, feedback);
        return feedback;
    }

    /** A claim whose basis is a result the turn's developer can read. */
    public static UUID claimedWithReadableSupport(JdbcTemplate jdbc, Result result, UUID turnId, String body) {
        long developerAccountId = Objects.requireNonNull(result.getAboutAccountId());
        UUID feedback = UUID.randomUUID();
        feedback(
                jdbc,
                result.getWorkspaceId(),
                developerAccountId,
                body,
                feedback,
                result.getReviewId(),
                result.getItemId());
        copy(jdbc, result.getWorkspaceId(), turnId, feedback);
        jdbc.update(
                "INSERT INTO text_source(id,workspace_id,feedback_id,result_id,person_account_id,ordinal)"
                        + " VALUES (?,?,?,?,?,0)",
                FeedbackIds.basis(feedback, result.getId(), null),
                result.getWorkspaceId(),
                feedback,
                result.getId(),
                developerAccountId);
        return feedback;
    }

    private static void feedback(
            JdbcTemplate jdbc,
            long workspaceId,
            long developerAccountId,
            String body,
            UUID feedback,
            UUID review,
            long item) {
        jdbc.update(
                "INSERT INTO feedback(id,workspace_id,review_id,item_id,item_kind,person_account_id,destination,state,stop_reason,body,"
                        + "created_at) VALUES (?,?,?,?,(SELECT kind FROM item WHERE id=? AND workspace_id=?),?,'CONVERSATION','UNCONFIRMED','DELIVERY_UNCONFIRMED',?,now())",
                feedback,
                workspaceId,
                review,
                item,
                item,
                workspaceId,
                developerAccountId,
                body);
    }

    private static void copy(JdbcTemplate jdbc, long workspaceId, @Nullable UUID turnId, UUID feedback) {
        UUID copy = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO feedback_copy(id,workspace_id,feedback_id,kind,position,chat_state,chat_write_key,chat_write_started_at,"
                        + "conversation_turn_id,stop_reason,chat_readback,created_at) VALUES (?,?,?,'CHAT_TURN',0,'WRITE_STARTED',?,"
                        + "now(),?,'DELIVERY_UNCONFIRMED','UNKNOWN',now())",
                copy,
                workspaceId,
                feedback,
                copy.toString(),
                turnId);
    }

    public static void delivered(JdbcTemplate jdbc, long workspace, UUID turn, UUID entry, UUID feedback) {
        int posted = jdbc.update("""
                UPDATE feedback_copy c SET chat_state='POSTED', chat_posted_at=clock_timestamp(),
                    chat_readback=NULL, chat_last_error=NULL, stop_reason=NULL, conversation_entry_id=?
                FROM feedback f JOIN conversation_entry e ON e.workspace_id=f.workspace_id
                    AND e.account_id=f.person_account_id
                WHERE c.workspace_id=? AND c.conversation_turn_id=? AND c.feedback_id=?
                    AND (f.id,f.workspace_id)=(c.feedback_id,c.workspace_id) AND e.id=?
                """, entry, workspace, turn, feedback, entry);
        if (posted == 0) {
            unconfirmed(jdbc, workspace, feedback);
            return;
        }
        jdbc.update("""
                UPDATE feedback SET state='DELIVERED', delivered_at=clock_timestamp(), stop_reason=NULL
                WHERE workspace_id=? AND id=?
                """, workspace, feedback);
    }

    public static void unconfirmed(JdbcTemplate jdbc, long workspace, UUID feedback) {
        jdbc.update("""
                UPDATE feedback_copy SET chat_last_error='Slack did not confirm what Hephaestus''s answer showed.'
                WHERE workspace_id=? AND feedback_id=?
                """, workspace, feedback);
    }

    /** A write that was still in doubt when the upgrade removed the conversation receipt listener. */
    public static void unconfirmedAtUpgrade(JdbcTemplate jdbc, long workspace, UUID feedback) {
        jdbc.update("""
                UPDATE feedback_copy SET chat_last_error='The upgrade left this write unconfirmed.'
                WHERE workspace_id=? AND feedback_id=?
                """, workspace, feedback);
    }

    /** The feedback's state, and its conversation copy's state and the Hephaestus answer the copy names. */
    public static String settled(JdbcTemplate jdbc, UUID feedbackId) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT f.state||'/'||c.chat_state||'/'||COALESCE(CAST(c.conversation_entry_id AS text),'-') FROM feedback f"
                        + " JOIN feedback_copy c ON c.feedback_id=f.id AND c.workspace_id=f.workspace_id WHERE f.id=?",
                String.class,
                feedbackId));
    }
}
