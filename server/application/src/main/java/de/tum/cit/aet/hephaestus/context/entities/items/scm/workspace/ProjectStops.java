package de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** A host that retains indexed work when the workspace stops monitoring a project. */
public interface ProjectStops {
    IntegrationKind kind();

    ItemKind projectKind();

    boolean stop(long workspaceId, long connectionId, long nativeId, @Nullable UUID receipt);

    boolean stopAgain(long workspaceId, long connectionId, long nativeId);
}
