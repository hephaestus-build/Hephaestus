package de.tum.cit.aet.hephaestus.workspace.spi;

import java.util.List;

/** Active workspace roots for scheduling work across the instance. */
public interface ActiveWorkspaceIds {
    List<Long> activeWorkspaceIds();
}
