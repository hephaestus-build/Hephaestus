package de.tum.cit.aet.hephaestus.mentoring.together;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Transactional(readOnly = true)
interface PersonQuietRepository extends Repository<PersonQuiet, PersonQuiet.Id> {
    @Transactional
    PersonQuiet save(PersonQuiet quiet);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM PersonQuiet q WHERE q.id.workspaceId = :workspaceId AND q.id.accountId = :accountId")
    void end(@Param("workspaceId") long workspaceId, @Param("accountId") long accountId);

    @Query(
            "SELECT q FROM PersonQuiet q JOIN FETCH q.moment WHERE q.id.workspaceId = :workspaceId AND q.id.accountId = :accountId")
    Optional<PersonQuiet> find(@Param("workspaceId") long workspaceId, @Param("accountId") long accountId);

    @Query("""
            SELECT q.id.accountId FROM PersonQuiet q
            WHERE q.id.workspaceId = :workspaceId AND q.id.accountId IN :accountIds AND q.moment.dueAt > :now
            """)
    List<Long> among(
            @Param("workspaceId") long workspaceId,
            @Param("accountIds") Collection<Long> accountIds,
            @Param("now") Instant now);

    /** Compares the time in the same statement, so a longer time that the person set just before stays. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            DELETE FROM PersonQuiet q
            WHERE q.id.workspaceId = :workspaceId AND q.id.accountId = :accountId AND q.moment.dueAt <= :now
            """)
    int deleteOver(
            @Param("workspaceId") long workspaceId, @Param("accountId") long accountId, @Param("now") Instant now);

    /** The workspaces where a quiet time is over. */
    @WorkspaceAgnostic("The clock ends quiet times in every workspace; each is then ended inside its own workspace")
    @NativeQuery("SELECT w FROM public.workspaces_with_quiet_over(:now) w ORDER BY w")
    List<Long> workspacesWithQuietOver(@Param("now") Instant now);

    @Query("""
            SELECT q FROM PersonQuiet q JOIN FETCH q.moment WHERE q.id.workspaceId = :workspaceId AND q.moment.dueAt <= :now
            ORDER BY q.id.accountId
            """)
    List<PersonQuiet> over(@Param("workspaceId") long workspaceId, @Param("now") Instant now);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query("DELETE FROM PersonQuiet x WHERE x.id.workspaceId = :workspaceId")
    void deleteOf(@Param("workspaceId") long workspaceId);
}
