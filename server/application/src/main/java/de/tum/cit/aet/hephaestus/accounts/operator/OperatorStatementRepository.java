package de.tum.cit.aet.hephaestus.accounts.operator;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

@WorkspaceAgnostic("One row for the whole instance: a CHECK allows only id = 1, and the row names no workspace")
interface OperatorStatementRepository extends Repository<OperatorStatement, Long> {
    @Query("""
            SELECT new de.tum.cit.aet.hephaestus.accounts.operator.OperatorStatementState(
                s.name, s.statementUrl, s.supportResources, s.revision)
            FROM OperatorStatement s WHERE s.id = 1
            """)
    Optional<OperatorStatementState> findState();

    /** Returns 0 when another change came first. */
    @Modifying
    @Query(value = """
            UPDATE operator_statement SET name = :name, statement_url = :statementUrl,
                support_resources = :supportResources, revision = gen_random_uuid()
            WHERE id = 1 AND revision = :expected
            """, nativeQuery = true)
    int update(
            @Param("expected") UUID expected,
            @Param("name") @Nullable String name,
            @Param("statementUrl") @Nullable String statementUrl,
            @Param("supportResources") @Nullable String supportResources);

    /** The first statement of an instance. Returns 0 when another change came first. */
    @Modifying
    @Query(value = """
            INSERT INTO operator_statement (id, name, statement_url, support_resources)
            VALUES (1, :name, :statementUrl, :supportResources) ON CONFLICT (id) DO NOTHING
            """, nativeQuery = true)
    int insert(
            @Param("name") @Nullable String name,
            @Param("statementUrl") @Nullable String statementUrl,
            @Param("supportResources") @Nullable String supportResources);
}
