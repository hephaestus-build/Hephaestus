package de.tum.cit.aet.hephaestus.evaluation.cases;

import jakarta.persistence.QueryHint;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
import org.hibernate.jpa.HibernateHints;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.QueryHints;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Each statement binds the workspace beside the row policy. */
@Transactional(readOnly = true)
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

    /** What one write stores. {@code expected} is the name of the outcome, absent while the expectation is open. */
    record Change(
            long workspaceId,
            UUID caseId,
            long practiceId,
            @Nullable Long aboutAccount,
            @Nullable String aboutRole,
            long version,
            @Nullable String expected,
            String why,
            String provenBy,
            long account,
            Instant at) {}

    /** Adds the first expectation of its key. It changes nothing when another admin added one before. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @NativeQuery("""
            INSERT INTO case_expectation(id,workspace_id,case_id,practice_id,about_account_id,about_role,
              decided_at_version_id,expected,why,proven_by,revision,changed_by,changed_at)
            VALUES(:id,:#{#c.workspaceId()},:#{#c.caseId()},:#{#c.practiceId()},
              CAST(:#{#c.aboutAccount()} AS bigint),CAST(:#{#c.aboutRole()} AS varchar),
              :#{#c.version()},CAST(:#{#c.expected()} AS varchar),:#{#c.why()},:#{#c.provenBy()},1,
              :#{#c.account()},:#{#c.at()})
            ON CONFLICT DO NOTHING
            """)
    int insert(@Param("id") UUID id, @Param("c") Change change);

    /** Changes the expectation only while it has the revision that the admin read. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @NativeQuery("""
            UPDATE case_expectation SET decided_at_version_id=:#{#c.version()},
              expected=CAST(:#{#c.expected()} AS varchar),why=:#{#c.why()},proven_by=:#{#c.provenBy()},wrong=NULL,
              revision=revision+1,changed_by=:#{#c.account()},changed_at=:#{#c.at()}
            WHERE workspace_id=:#{#c.workspaceId()} AND case_id=:#{#c.caseId()}
              AND practice_id=:#{#c.practiceId()} AND revision=:revision
              AND about_account_id IS NOT DISTINCT FROM CAST(:#{#c.aboutAccount()} AS bigint)
              AND about_role IS NOT DISTINCT FROM CAST(:#{#c.aboutRole()} AS varchar)
            """)
    int update(@Param("c") Change change, @Param("revision") long revision);

    @NativeQuery("SELECT why FROM case_expectation WHERE workspace_id=:workspaceId AND changed_by=:account")
    @QueryHints(@QueryHint(name = HibernateHints.HINT_FETCH_SIZE, value = "256"))
    Stream<String> authoredWords(long workspaceId, long account);

    interface Explanation {
        UUID getId();

        String getWords();
    }

    @NativeQuery("SELECT id, why AS words FROM case_expectation WHERE workspace_id=:workspaceId")
    @QueryHints(@QueryHint(name = HibernateHints.HINT_FETCH_SIZE, value = "256"))
    Stream<Explanation> explanations(long workspaceId);

    @Modifying
    @Transactional(propagation = Propagation.MANDATORY)
    @NativeQuery("""
            UPDATE case_expectation SET why='[erased]', revision=revision+1
            WHERE workspace_id=:workspaceId AND id IN (:ids)
            """)
    int eraseExplanations(long workspaceId, List<UUID> ids);
}
