package de.tum.cit.aet.hephaestus.context.queries;

import java.util.List;

/** Names the people who contribute to Hephaestus itself. The adapter of the host of its repository answers. */
public interface ProjectContributors {
    /** Sorted by the number of contributions, highest first. The service can return an earlier complete list if the host is unavailable. */
    List<ContributorDTO> getGlobalContributors();
}
