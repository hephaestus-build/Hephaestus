package de.tum.cit.aet.hephaestus.calibration.cases;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/** Each statement binds the workspace beside the row policy. */
interface CaseExpectationRepository extends Repository<CaseExpectation, UUID> {
    String SAME_ABOUT = """
             AND about_account_id IS NOT DISTINCT FROM CAST(:aboutAccount AS bigint)
             AND about_role IS NOT DISTINCT FROM CAST(:aboutRole AS varchar)
            """;

    @Query("""
            select e from CaseExpectation e where e.workspaceId=:workspaceId and e.caseId in :cases
            order by e.caseId, e.practiceId, e.aboutAccountId, e.aboutRole
            """)
    List<CaseExpectation> findOfCases(@Param("workspaceId") long workspaceId, @Param("cases") Collection<UUID> cases);

    @NativeQuery("SELECT * FROM case_expectation WHERE workspace_id=:workspaceId AND case_id=:caseId"
            + " AND practice_id=:practiceId" + SAME_ABOUT)
    Optional<CaseExpectation> find(
            @Param("workspaceId") long workspaceId,
            @Param("caseId") UUID caseId,
            @Param("practiceId") long practiceId,
            @Param("aboutAccount") @Nullable Long aboutAccount,
            @Param("aboutRole") @Nullable String aboutRole);

    /** Adds the first expectation of its key. It changes nothing when another admin added one before. */
    @Modifying
    @NativeQuery("""
            INSERT INTO case_expectation(id,workspace_id,case_id,practice_id,about_account_id,about_role,
              decided_at_version_id,expected,why,proven_by,revision,changed_by,changed_at)
            VALUES(:id,:workspaceId,:caseId,:practiceId,CAST(:aboutAccount AS bigint),CAST(:aboutRole AS varchar),
              :version,CAST(:expected AS varchar),:why,:provenBy,1,:account,:at)
            ON CONFLICT DO NOTHING
            """)
    int insert(
            @Param("id") UUID id,
            @Param("workspaceId") long workspaceId,
            @Param("caseId") UUID caseId,
            @Param("practiceId") long practiceId,
            @Param("aboutAccount") @Nullable Long aboutAccount,
            @Param("aboutRole") @Nullable String aboutRole,
            @Param("version") long version,
            @Param("expected") @Nullable String expected,
            @Param("why") String why,
            @Param("provenBy") String provenBy,
            @Param("account") long account,
            @Param("at") Instant at);

    /** Changes the expectation only while it has the revision that the admin read. */
    @Modifying
    @NativeQuery("""
            UPDATE case_expectation SET decided_at_version_id=:version,expected=CAST(:expected AS varchar),why=:why,
              proven_by=:provenBy,wrong=NULL,revision=revision+1,changed_by=:account,changed_at=:at
            WHERE workspace_id=:workspaceId AND case_id=:caseId AND practice_id=:practiceId AND revision=:revision
            """ + SAME_ABOUT)
    int update(
            @Param("workspaceId") long workspaceId,
            @Param("caseId") UUID caseId,
            @Param("practiceId") long practiceId,
            @Param("aboutAccount") @Nullable Long aboutAccount,
            @Param("aboutRole") @Nullable String aboutRole,
            @Param("revision") long revision,
            @Param("version") long version,
            @Param("expected") @Nullable String expected,
            @Param("why") String why,
            @Param("provenBy") String provenBy,
            @Param("account") long account,
            @Param("at") Instant at);
}
