package de.tum.cit.aet.hephaestus.conversation;

import de.tum.cit.aet.hephaestus.core.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.core.auth.spi.AccountTeamMessageExport;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

public interface TeamMessageExportRepository extends Repository<TeamMessage, UUID> {

    /** The words that the account wrote in team discussions and still has, in every workspace, oldest first. */
    @WorkspaceAgnostic("The self-service export reads the account's own messages in every workspace")
    @NativeQuery("""
            SELECT w.slug, t.review_id, m.body, m.created_at
            FROM team_message m
            JOIN team_thread t ON t.id = m.thread_id AND t.workspace_id = m.workspace_id
            JOIN workspace w ON w.id = m.workspace_id
            WHERE m.author_account_id = :accountId AND m.body IS NOT NULL
            ORDER BY m.created_at, m.id
            """)
    List<AccountTeamMessageExport.Message> findOwnTeamMessages(@Param("accountId") long accountId);
}
