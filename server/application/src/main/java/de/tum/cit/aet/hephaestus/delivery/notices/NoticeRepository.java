package de.tum.cit.aet.hephaestus.delivery.notices;

import java.util.List;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

interface NoticeRepository extends Repository<Notice, Notice.Key> {
    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.delivery.notices.WorkspaceNoticeDTO(
            n.tool, n.cause, n.action, n.openedAt, n.closedAt)
        FROM Notice n WHERE n.workspaceId = :workspaceId
        ORDER BY n.closedAt DESC NULLS FIRST, n.openedAt DESC, n.tool, n.cause
        """)
    List<WorkspaceNoticeDTO> list(long workspaceId);

    @Modifying
    @Query("DELETE FROM Notice n WHERE n.workspaceId = :workspaceId")
    void purge(long workspaceId);
}
