package de.tum.cit.aet.hephaestus.project;

import de.tum.cit.aet.hephaestus.core.WorkspaceAgnostic;
import java.util.UUID;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/** Team decisions are append-only; nothing writes them yet. */
public interface TeamDecisionRepository extends Repository<TeamDecision, UUID> {
    /** Keeps every record the account wrote and drops its name; the append-only guard admits only this change. */
    @WorkspaceAgnostic("Account erasure spans workspaces")
    @Modifying
    @Query(value = "UPDATE team_decision SET decided_by = NULL WHERE decided_by = :accountId", nativeQuery = true)
    void eraseAuthor(@Param("accountId") long accountId);
}
