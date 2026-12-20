package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/** A team's ordering row ({@link MentorTeamOwner}): its one writer and its lock. */
@WorkspaceAgnostic("The statement names the team's workspace; row-level security scopes it to the bound team")
interface MentorTeamOwnerRepository extends Repository<MentorTeamOwner, MentorTeamOwner.Key> {
    /** A team gets its row with its first work; a row that stands stays. The caller holds the team's binding. */
    @Modifying
    @Query(value = """
            INSERT INTO mentor_team_owner(workspace_id, team_id) VALUES (:workspace, :team)
            ON CONFLICT DO NOTHING
            """, nativeQuery = true)
    int upsert(@Param("workspace") long workspace, @Param("team") UUID team);

    /** The team's serialization row, or nothing while another transition holds it. */
    @Query(value = """
            SELECT team_id FROM mentor_team_owner WHERE workspace_id = :workspace AND team_id = :team
            FOR UPDATE SKIP LOCKED
            """, nativeQuery = true)
    Optional<UUID> lockOrSkip(@Param("workspace") long workspace, @Param("team") UUID team);
}
