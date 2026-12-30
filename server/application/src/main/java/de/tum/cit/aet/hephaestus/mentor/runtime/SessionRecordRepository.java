package de.tum.cit.aet.hephaestus.mentor.runtime;

import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface SessionRecordRepository extends JpaRepository<SessionRecord, String> {
    /** Records the session before its first event leaves. A repetition changes nothing. */
    @Modifying
    @Query(value = """
            INSERT INTO session (address, workspace_id, account_id, state, created_at)
            VALUES (:address, :workspaceId, :accountId, 'OPEN', now())
            ON CONFLICT (address) DO NOTHING
            """, nativeQuery = true)
    int record(
            @Param("address") String address,
            @Param("workspaceId") long workspaceId,
            @Param("accountId") @Nullable Long accountId);
}
