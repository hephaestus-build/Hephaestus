package de.tum.cit.aet.hephaestus.practices.spi;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The review setup that staff offered each project team (ADR 0165 decision 10), for a module that does not own setups.
 * It names configuration only: the setup and the practices that review the team's work.
 */
public interface TeamReviewSetups {

    /**
     * The standing setup of each named team that has one, in one read. A team without a standing setup has no entry.
     * A team of another workspace has none either.
     */
    Map<UUID, Offered> standingOf(long workspaceId, Collection<UUID> teamIds);

    /** A team's standing setup and the slugs of its practices in use, sorted. */
    record Offered(UUID setupId, List<String> practiceSlugs) {}
}
