package de.tum.cit.aet.hephaestus.delivery.spi;

import de.tum.cit.aet.hephaestus.delivery.notices.WorkspaceNoticeDTO;
import java.util.List;

public interface WorkspaceNotices {
    List<WorkspaceNoticeDTO> list(long workspaceId);
}
