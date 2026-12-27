package de.tum.cit.aet.hephaestus.mentor.conversation;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

public interface TeamMessageExportRepository extends Repository<TeamMessage, UUID> {

    /** The words that the account wrote in team discussions and still has, in every workspace, oldest first. */
    @WorkspaceAgnostic("The self-service export reads the account's own messages in every workspace")
    @NativeQuery("""
            SELECT m.workspace_id, t.review_id, m.body, m.created_at, m.question_closure
            FROM team_message m
            JOIN team_thread t ON t.id = m.thread_id AND t.workspace_id = m.workspace_id
            WHERE m.author_account_id = :accountId AND m.body IS NOT NULL
            ORDER BY m.created_at, m.id
            """)
    List<OwnTeamMessage> findOwnTeamMessages(@Param("accountId") long accountId);

    record OwnTeamMessage(
            long workspaceId,
            UUID reviewId,
            String text,
            Instant writtenAt,
            @Nullable String questionClosure) {}
}
