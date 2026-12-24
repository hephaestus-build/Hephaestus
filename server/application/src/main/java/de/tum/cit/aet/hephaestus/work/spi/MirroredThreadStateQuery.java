package de.tum.cit.aet.hephaestus.work.spi;

import java.util.Collection;
import java.util.Map;

/**
 * Whether provider threads on work items are resolved, as Hephaestus's mirror of the provider last recorded them. A
 * thread ref is a GitHub review thread's node id or a GitLab discussion's global id.
 */
public interface MirroredThreadStateQuery {
    /**
     * True for a resolved thread, false for an unresolved one, keyed by thread ref. A ref without a mirrored thread on
     * one of {@code itemIds} in the workspace is absent.
     */
    Map<String, Boolean> resolved(long workspaceId, Collection<Long> itemIds, Collection<String> threadRefs);
}
