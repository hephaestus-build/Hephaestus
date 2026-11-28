package de.tum.cit.aet.hephaestus.conversation;

import de.tum.cit.aet.hephaestus.core.WorkspaceAgnostic;
import java.util.UUID;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/** Team messages have no writer yet. */
public interface TeamMessageRepository extends Repository<TeamMessage, UUID> {

    /** Empties every message that the account wrote and removes its name. Each row keeps its position. */
    @WorkspaceAgnostic("Account erasure spans workspaces")
    @Modifying
    @Query(
            value = "UPDATE team_message SET author_account_id = NULL, body = NULL, redacted_at = clock_timestamp()"
                    + " WHERE author_account_id = :accountId",
            nativeQuery = true)
    void redactMessagesOfAuthor(@Param("accountId") long accountId);
}
