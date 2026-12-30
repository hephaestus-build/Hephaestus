package de.tum.cit.aet.hephaestus.work.spi;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.work.contract.ItemOrigins;
import java.util.UUID;

/** The caller proves editor access and selects an admitted citation on this version. */
public interface BoardSectionReader {
    EvidencePiece section(long workspaceId, long boardId, UUID versionId, String elementId);

    /** Use the stored id of the board that the reader opened. Its key must stay private. */
    static ProviderReference reference(ItemOrigins.References references, long boardId) {
        var source = references.submission(ItemKind.CAPTURED_BOARD).orElse(null);
        if (source == null) return ProviderReference.UNAVAILABLE;
        var name = source.name();
        return new ProviderReference.Visible(
                "AVAILABLE",
                Long.toString(boardId),
                ItemKind.CAPTURED_BOARD,
                new ProviderReference.Origin(source.sourceKey(), source.tool(), source.toolName(), null),
                new ProviderReference.Noun(name.one(), name.many()),
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null);
    }
}
