package de.tum.cit.aet.hephaestus.operations.research;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

/** The instant and the members that one repeatable-read research snapshot starts from. */
interface ResearchDatasetRepository extends Repository<ResearchDisclosure, UUID> {
    @WorkspaceAgnostic("The current transaction time reads no workspace-owned table")
    @Query(value = "SELECT now()", nativeQuery = true)
    Instant cutoff();

    @Query(
            value = "SELECT account_id FROM membership WHERE workspace_id = :workspaceId"
                    + " AND (NOT never_joined OR left_at IS NULL)",
            nativeQuery = true)
    List<Long> members(long workspaceId);

    /** The kind of each item that a result or a piece of feedback is about. */
    @Query(value = """
        SELECT i.id AS id, i.kind AS kind FROM item i
         WHERE i.workspace_id = :workspaceId AND i.id = ANY(CAST(:itemIds AS bigint[]))
        """, nativeQuery = true)
    List<ItemRow> items(long workspaceId, Long[] itemIds);

    interface ItemRow {
        long getId();

        String getKind();
    }
}
