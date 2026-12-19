package de.tum.cit.aet.hephaestus.work.integration.submission.adapter;

import de.tum.cit.aet.hephaestus.work.integration.submission.TeamElement;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/** The label of an element, with the version of its snapshot. */
interface TeamSnapshotElementsRepository extends Repository<TeamElement, UUID> {

    @NativeQuery("""
        SELECT e.snapshot_id AS snapshotId, e.element_id AS elementId, s.version_id AS versionId, e.label AS label
        FROM team_element e
        JOIN unnest(CAST(:snapshotIds AS uuid[]), CAST(:elementIds AS text[])) AS wanted(snapshot_id, element_id)
          ON e.snapshot_id = wanted.snapshot_id AND e.element_id = wanted.element_id
        JOIN team_snapshot s ON s.id = e.snapshot_id AND s.workspace_id = e.workspace_id
        JOIN team_item_version v ON v.id = s.version_id AND v.workspace_id = s.workspace_id
        JOIN team_item i ON i.id = v.item_id AND i.workspace_id = v.workspace_id
        WHERE e.workspace_id = :workspaceId AND i.team_id = :teamId
        """)
    List<Row> findIn(
            @Param("workspaceId") long workspaceId,
            @Param("teamId") UUID teamId,
            @Param("snapshotIds") UUID[] snapshotIds,
            @Param("elementIds") String[] elementIds);

    record Row(UUID snapshotId, String elementId, UUID versionId, String label) {}
}
