package de.tum.cit.aet.hephaestus.work.integration.core.spi;

import java.util.Collection;
import java.util.Set;

public interface ThreadSourceLiveness {
    Set<Long> activeThreadIds(long workspaceId, Collection<Long> threadIds);
}
