package de.tum.cit.aet.hephaestus.mentor.together;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

interface PersonQuietRepository extends Repository<PersonQuiet, PersonQuiet.Id> {
    PersonQuiet save(PersonQuiet quiet);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM PersonQuiet q WHERE q.id.workspaceId = :workspaceId AND q.id.accountId = :accountId")
    void end(@Param("workspaceId") long workspaceId, @Param("accountId") long accountId);

    @Query("SELECT q FROM PersonQuiet q WHERE q.id.workspaceId = :workspaceId AND q.id.accountId = :accountId")
    Optional<PersonQuiet> find(@Param("workspaceId") long workspaceId, @Param("accountId") long accountId);

    @Query("""
            SELECT q.id.accountId FROM PersonQuiet q
            WHERE q.id.workspaceId = :workspaceId AND q.id.accountId IN :accountIds AND q.until > :now
            """)
    List<Long> among(
            @Param("workspaceId") long workspaceId,
            @Param("accountIds") Collection<Long> accountIds,
            @Param("now") Instant now);

    /** Compares the time in the same statement, so a longer time that the person set just before stays. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            DELETE FROM PersonQuiet q
            WHERE q.id.workspaceId = :workspaceId AND q.id.accountId = :accountId AND q.until <= :now
            """)
    int deleteOver(
            @Param("workspaceId") long workspaceId, @Param("accountId") long accountId, @Param("now") Instant now);

    /** The quiet times that are over, in every workspace: the clock ends them. */
    @WorkspaceAgnostic("The clock ends quiet times in every workspace; each is then ended inside its own workspace")
    @Query("SELECT q FROM PersonQuiet q WHERE q.until <= :now ORDER BY q.id.workspaceId, q.id.accountId")
    List<PersonQuiet> over(@Param("now") Instant now);
}
