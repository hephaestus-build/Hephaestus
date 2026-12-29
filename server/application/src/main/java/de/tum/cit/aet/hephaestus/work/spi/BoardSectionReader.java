package de.tum.cit.aet.hephaestus.work.spi;

import java.util.UUID;

/** The caller proves editor access and selects an admitted citation on this version. */
public interface BoardSectionReader {
    EvidencePieceDTO section(long workspaceId, long boardId, UUID versionId, String elementId);
}
