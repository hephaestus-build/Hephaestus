package de.tum.cit.aet.hephaestus.reviews.disputes;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.disputes.contract.FindingDisputes;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Clock;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
@ConditionalOnServerRole
@RequiredArgsConstructor
class StoredFindingDisputes implements FindingDisputes {
    /** The open Disputes {@code d} of the person about the Finding of the version {@code asked}. */
    private static final String OPEN = """
        reviews.dispute d JOIN reviews.finding_version v ON v.id=d.finding_version_id AND v.workspace_id=d.workspace_id
        WHERE d.workspace_id=:workspace AND d.created_by_id=:account AND d.decision IS NULL
          AND v.finding_id=asked.finding_id
        """;

    private final JdbcClient jdbc;
    private final DisputeAuthors authors;
    private final Clock clock;

    @Override
    @Transactional
    public void open(long workspaceId, long accountId, UUID findingVersion, @Nullable String reason) {
        authors.hold(accountId);
        jdbc.sql("""
                INSERT INTO reviews.dispute(id,workspace_id,finding_version_id,about,reason,created_by_id,created_at)
                SELECT gen_random_uuid(),asked.workspace_id,asked.id,'CLAIM',:reason,:account,CAST(:at AS timestamptz)
                FROM reviews.finding_version asked WHERE asked.workspace_id=:workspace AND asked.id=:version
                  AND NOT EXISTS (SELECT FROM
                """ + OPEN + ")")
                .param("workspace", workspaceId)
                .param("account", accountId)
                .param("version", findingVersion)
                .param("reason", reason == null || reason.isBlank() ? null : reason.strip(), Types.VARCHAR)
                .param("at", Timestamp.from(clock.instant()))
                .update();
    }

    @Override
    @Transactional
    public void takeBack(long workspaceId, long accountId, UUID findingVersion) {
        authors.hold(accountId);
        jdbc.sql("""
                DELETE FROM reviews.dispute WHERE workspace_id=:workspace AND decision IS NULL AND id IN (
                  SELECT d.id FROM reviews.finding_version asked CROSS JOIN LATERAL (SELECT d.id FROM
                """ + OPEN + ") d WHERE asked.workspace_id=:workspace AND asked.id=:version)")
                .param("workspace", workspaceId)
                .param("account", accountId)
                .param("version", findingVersion)
                .update();
    }

    @Override
    @Transactional(readOnly = true)
    public Map<UUID, Said> of(long workspaceId, long accountId, Collection<UUID> findingVersions) {
        var said = new HashMap<UUID, Said>();
        if (findingVersions.isEmpty()) return said;
        jdbc.sql("""
                SELECT asked.id,d.created_at,d.reason FROM reviews.finding_version asked
                CROSS JOIN LATERAL (SELECT d.created_at,d.reason FROM
                """ + OPEN + """
                 ORDER BY d.created_at DESC,d.id LIMIT 1) d
                WHERE asked.workspace_id=:workspace AND asked.id = ANY(CAST(:versions AS uuid[]))
                """)
                .param("workspace", workspaceId)
                .param("account", accountId)
                .param("versions", findingVersions.toArray(UUID[]::new))
                .query(row -> {
                    said.put(
                            row.getObject("id", UUID.class),
                            new Said(row.getTimestamp("created_at").toInstant(), row.getString("reason")));
                });
        return said;
    }
}
