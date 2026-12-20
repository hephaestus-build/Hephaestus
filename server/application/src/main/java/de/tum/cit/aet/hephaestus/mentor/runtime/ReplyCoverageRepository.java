package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

@ConditionalOnServerRole
interface ReplyCoverageRepository extends Repository<MentorRequest, UUID> {
    @Query(value = """
        SELECT r.id FROM mentor_request r
        JOIN mentor_source s ON s.id = r.source_id AND s.account_id = r.account_id AND s.owner_kind = 'PERSONAL'
        WHERE s.workspace_id = :workspaceId
          AND r.account_id = :accountId AND r.owner_kind = 'PERSONAL' AND r.id = :requestId
        FOR UPDATE OF r
        """, nativeQuery = true)
    Optional<UUID> lockRequest(
            @Param("workspaceId") long workspaceId,
            @Param("accountId") long accountId,
            @Param("requestId") UUID requestId);

    @Modifying
    @Query(value = """
        INSERT INTO reply_coverage (workspace_id, source_key, account_id, request_id, delivery_key)
        VALUES (:workspaceId, :sourceKey, :accountId, :requestId, :deliveryKey)
        ON CONFLICT (workspace_id, source_key) DO NOTHING
        """, nativeQuery = true)
    int insert(
            @Param("workspaceId") long workspaceId,
            @Param("sourceKey") String sourceKey,
            @Param("accountId") long accountId,
            @Param("requestId") UUID requestId,
            @Param("deliveryKey") String deliveryKey);

    @Query(value = """
        SELECT delivery_key FROM reply_coverage
        WHERE workspace_id = :workspaceId AND source_key = :sourceKey
        """, nativeQuery = true)
    Optional<String> findKey(@Param("workspaceId") long workspaceId, @Param("sourceKey") String sourceKey);
}
