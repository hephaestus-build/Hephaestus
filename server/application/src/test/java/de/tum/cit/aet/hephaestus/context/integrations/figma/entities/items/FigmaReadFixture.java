package de.tum.cit.aet.hephaestus.context.integrations.figma.entities.items;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemSourceAccess;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** The shared file query joins the active connection on the file's server. */
public final class FigmaReadFixture {
    private final FigmaFileRepository files = mock();
    private boolean listed = true;
    private long server = 1;

    public ItemSourceAccess reader(Connection connection, long item) {
        long workspace = connection.getWorkspaceId();
        var ref = new ItemRef(workspace, item, FigmaFileDescriptor.FILE, connection.getId());
        var file = new FigmaFileRepository.Selected(
                Long.toString(item), "abc123", "Checkout", "figma", "41", UUID.randomUUID(), true, "file:abc123");
        var version = new FigmaFileSource.Version(file, server, "writer", "author", 1, 1);
        when(files.versions(workspace, new Long[] {item}, Set.of(ref)))
                .thenAnswer(ignored ->
                        listed && connection.getState() == ConnectionState.ACTIVE && server == version.server()
                                ? Map.of(item, version)
                                : Map.of());
        return new FigmaFileSource(files);
    }

    public void withdraw() {
        listed = false;
    }

    public void changeServer() {
        server++;
    }

    public void assertNoWrite() {
        verify(files, atLeastOnce()).versions(anyLong(), any(), any());
        verifyNoMoreInteractions(files);
    }
}
