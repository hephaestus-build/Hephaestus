package de.tum.cit.aet.hephaestus.mentoring.feedback;

import java.util.concurrent.ThreadLocalRandom;

import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/** Feedback that an answer in Slack showed in an earlier release, as the upgrade to the runtime leaves it. */
public final class ConversationFeedbackRows {

    private ConversationFeedbackRows() {}

    private static void feedback(
            JdbcTemplate jdbc, long workspaceId, long developerAccountId, String body, UUID feedback) {
        var selectedKind = new ItemKind(ItemKind.GITHUB_PULL_REQUEST);
        long item = WorkFixtures.supply(
                        workspaceId,
                        WorkFixtures.active(workspaceId, selectedKind),
                        selectedKind,
                        Long.toString(
                                ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE)),
                        null)
                .itemId();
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
}
