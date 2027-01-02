package de.tum.cit.aet.hephaestus.mentoring.conversations.together;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Transactional(readOnly = true)
public interface PersonQuietRepository extends Repository<PersonQuiet, PersonQuiet.Id> {
    @Transactional
    PersonQuiet save(PersonQuiet quiet);

    @Query("SELECT q.momentId FROM PersonQuiet q WHERE q.id.workspaceId=:workspaceId AND q.id.accountId=:accountId")
    Optional<UUID> moment(long workspaceId, long accountId);

    @Transactional(propagation = Propagation.MANDATORY)
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT q FROM PersonQuiet q WHERE q.id.workspaceId=:workspaceId AND q.id.accountId=:accountId")
    Optional<PersonQuiet> lock(long workspaceId, long accountId);

    /** The workspaces where a quiet time is over. */
    @WorkspaceAgnostic("The clock ends quiet times in every workspace; each is then ended inside its own workspace")
    @NativeQuery("SELECT w FROM public.workspaces_with_quiet_over(:now) w ORDER BY w")
    List<Long> workspacesWithQuietOver(@Param("now") Instant now);

    @Query("""
            SELECT q FROM PersonQuiet q WHERE q.id.workspaceId=:workspaceId AND q.momentId IN :ids
            ORDER BY q.id.accountId
            """)
    List<PersonQuiet> over(long workspaceId, Collection<UUID> ids);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query("DELETE FROM PersonQuiet x WHERE x.id.workspaceId = :workspaceId")
    void deleteOf(@Param("workspaceId") long workspaceId);
}
