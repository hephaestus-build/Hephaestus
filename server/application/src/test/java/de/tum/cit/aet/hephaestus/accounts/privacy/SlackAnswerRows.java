package de.tum.cit.aet.hephaestus.accounts.privacy;

import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.time.Duration;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/** The committed delivery between the write fence and Slack's receipt. */
final class SlackAnswerRows {
    private SlackAnswerRows() {}

    static void sending(
            JdbcTemplate fixtureRows,
            long ws,
            long developer,
            long connection,
            String channel,
            String stamp,
            UUID answer,
            Duration age) {
        var place = UUID.randomUUID();
        WorkspaceTestFixtures.inWorkspace(fixtureRows, ws, rows -> {
            rows.update("""
                    INSERT INTO personal_message_place
                        (id,workspace_id,account_id,connection_id,channel,sender,native_id,revision)
                    VALUES (?,?,?,?,?,'UASKER',?,?)
                    """, place, ws, developer, connection, channel, stamp, stamp);
            rows.update("""
                    INSERT INTO personal_message_delivery
                        (place_id,workspace_id,account_id,connection_id,channel,message_id,delivery_key,state,updated_at)
                    VALUES (?,?,?,?,?,?,?,'sending',now()-make_interval(secs=>?))
                    """, place, ws, developer, connection, channel, answer, answer.toString(), age.toSeconds());
        });
    }
}
