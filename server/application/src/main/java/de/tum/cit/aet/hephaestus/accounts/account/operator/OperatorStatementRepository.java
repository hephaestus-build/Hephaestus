package de.tum.cit.aet.hephaestus.accounts.account.operator;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@WorkspaceAgnostic("The organization owns the operator statement for its workspaces")
@Transactional(readOnly = true)
interface OperatorStatementRepository extends Repository<OperatorStatement, Long> {
    @Query("""
            SELECT new de.tum.cit.aet.hephaestus.accounts.account.operator.OperatorStatementState(
                s.name, s.statementUrl, s.supportResources, s.revision)
            FROM OperatorStatement s WHERE s.organizationId = :organizationId
            """)
    Optional<OperatorStatementState> findState(@Param("organizationId") long organizationId);

    /** Returns 0 when another change came first. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = """
            UPDATE operator_statement SET name = :name, statement_url = :statementUrl,
                support_resources = :supportResources, revision = gen_random_uuid()
            WHERE organization_id = current_organization() AND revision = :expected
            """, nativeQuery = true)
    int update(
            @Param("expected") UUID expected,
            @Param("name") @Nullable String name,
            @Param("statementUrl") @Nullable String statementUrl,
            @Param("supportResources") @Nullable String supportResources);

    /** The first statement of an organization. Returns 0 when another change came first. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = """
            INSERT INTO operator_statement (organization_id, name, statement_url, support_resources)
            VALUES (current_organization(), :name, :statementUrl, :supportResources) ON CONFLICT (organization_id) DO NOTHING
            """, nativeQuery = true)
    int insert(
            @Param("name") @Nullable String name,
            @Param("statementUrl") @Nullable String statementUrl,
            @Param("supportResources") @Nullable String supportResources);
}
