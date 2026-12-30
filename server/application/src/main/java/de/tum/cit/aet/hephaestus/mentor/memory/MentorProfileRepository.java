package de.tum.cit.aet.hephaestus.mentor.memory;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

@WorkspaceAgnostic("The owner row policy scopes the profile to its account")
interface MentorProfileRepository extends JpaRepository<MentorProfile, Long> {
    @Query(
            value =
                    "SELECT count(pg_advisory_xact_lock(hashtextextended('mentor-profile:' || CAST(:accountId AS text), 0)))",
            nativeQuery = true)
    long lockOwner(@Param("accountId") long accountId);

    @Query(
            value =
                    "SELECT public.person_row_sweep('EXPORT_SOURCES_CHANGED', :accountId, CAST(NULL AS bigint), CAST(NULL AS timestamptz))",
            nativeQuery = true)
    int invalidateExports(@Param("accountId") long accountId);
}
