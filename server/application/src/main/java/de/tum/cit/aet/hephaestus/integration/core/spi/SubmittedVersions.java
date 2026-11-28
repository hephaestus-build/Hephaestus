package de.tum.cit.aet.hephaestus.integration.core.spi;

import java.util.Collection;
import java.util.Map;
import java.util.UUID;

/**
 * Whether the submitted versions that reviews of team work read still exist (ADR 0165). The module that stores
 * submitted work implements it. An end is permanent: a version that has ended never becomes available again.
 */
public interface SubmittedVersions {

    /** The state of each of {@code versions}, all of one workspace. */
    Map<Ref, State> states(long workspaceId, Collection<Ref> versions);

    /** A version of one team item. */
    record Ref(long teamItemId, UUID versionId) {}

    enum State {
        AVAILABLE,
        /** Withdrawn, erased, expired or past its expiry date, or its team item is removed or gone. */
        ENDED,
        /** The team item stands and holds no such version, which no writer should record. */
        UNKNOWN
    }
}
